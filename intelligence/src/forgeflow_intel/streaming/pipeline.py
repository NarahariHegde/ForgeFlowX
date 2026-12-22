"""Online scoring pipeline: reading → quality → window → features → score → prediction.

Pure domain logic with no Kafka imports: transport is injected through the
``ports`` module, so the same pipeline runs against Kafka in production and
against in-memory fakes in tests.
"""
from __future__ import annotations

import hashlib
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Callable, Mapping

import numpy as np

from ..anomaly.alerting import AlertPolicy
from ..anomaly.detectors import AnomalyModel
from ..features.windows import (FEATURE_SET_VERSION, MIN_VALID_FRACTION, WINDOW_SIZE,
                                compute_window_features, valid_fraction)
from ..telemetry.quality import QualityMonitor
from ..telemetry.schema import TelemetryReading

PREDICTION_SCHEMA_VERSION = 1
BASELINE_WINDOWS = 48  # one day of quiet windows before a new machine gets its own baseline
MAX_GAP_SECONDS = 600  # a longer silence than this ends the current window


@dataclass(frozen=True, slots=True)
class ActiveModel:
    name: str
    version: str
    model: AnomalyModel


@dataclass(slots=True)
class _MachineState:
    rows: list[np.ndarray] = field(default_factory=list)
    start_ts: int = 0
    last_ts: int = 0
    policy: AlertPolicy = field(default_factory=AlertPolicy)
    warmup: list[np.ndarray] = field(default_factory=list)   # quiet windows of a machine without a baseline
    warmup_version: str = ""


def _iso(ts: int) -> str:
    return datetime.fromtimestamp(ts, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class ScoringPipeline:
    """Keyed, per-machine tumbling-window state. Kafka partitions by machine_id, so a
    machine's readings arrive in order on one consumer and this state needs no locking."""

    def __init__(self, model_supplier: Callable[[], ActiveModel | None],
                 quality: QualityMonitor | None = None, window_size: int = WINDOW_SIZE,
                 baseline_windows: int = BASELINE_WINDOWS, max_gap_s: int = MAX_GAP_SECONDS) -> None:
        self._baseline_windows = baseline_windows
        self._max_gap_s = max_gap_s
        self._model_supplier = model_supplier
        self._quality = quality or QualityMonitor()
        self._window = window_size
        self._state: dict[str, _MachineState] = {}
        self.counters = {"readings": 0, "discarded": 0, "predictions": 0, "insufficient_data": 0,
                         "no_model": 0, "baselines_learned": 0, "windows_reset_by_gap": 0}

    @property
    def quality(self) -> QualityMonitor:
        return self._quality

    def process(self, event: Mapping[str, Any]) -> dict[str, Any] | None:
        """Consume one telemetry event; return a prediction event when a window closes."""
        reading = TelemetryReading.from_event(event)  # raises InvalidReading → caller dead-letters
        self.counters["readings"] += 1
        values, _ = self._quality.inspect(reading)
        if values is None:
            self.counters["discarded"] += 1
            return None

        state = self._state.setdefault(reading.machine_id, _MachineState())
        if state.rows and reading.ts - state.last_ts > self._max_gap_s:
            # Never let a window span an outage (machine offline, partition moved away and
            # back): the readings on either side of the gap do not belong together.
            state.rows = []
            self.counters["windows_reset_by_gap"] += 1
        if not state.rows:
            state.start_ts = reading.ts
        state.last_ts = reading.ts
        state.rows.append(values)
        if len(state.rows) < self._window:
            return None

        window = np.vstack(state.rows)
        state.rows = []
        return self._score_window(reading, state, window)

    def _score_window(self, reading: TelemetryReading, state: _MachineState,
                      window: np.ndarray) -> dict[str, Any] | None:
        quality_fraction = float(valid_fraction(window))
        if quality_fraction < MIN_VALID_FRACTION:
            self.counters["insufficient_data"] += 1
            return None
        active = self._model_supplier()
        if active is None:
            self.counters["no_model"] += 1
            return None

        features = compute_window_features(window, reading.ts)
        machine = [reading.machine_id]
        baseline = "machine" if active.model.has_baseline(reading.machine_id) else "fleet"
        score = float(active.model.score(features, machine)[0])
        exceeds = score > active.model.threshold
        if baseline == "fleet":
            self._warm_up(active, reading.machine_id, state, features, exceeds)
        alert_state = state.policy.update(exceeds)
        self.counters["predictions"] += 1
        # Deterministic id: a replayed window yields the same event, so consumers can deduplicate.
        event_id = hashlib.sha256(
            f"{reading.machine_id}|{reading.ts}|{active.name}|{active.version}".encode()
        ).hexdigest()[:32]
        return {
            "event_id": event_id,
            "schema_version": PREDICTION_SCHEMA_VERSION,
            "machine_id": reading.machine_id,
            "facility_id": reading.facility_id,
            "window_start": _iso(state.start_ts),
            "window_end": _iso(reading.ts),
            "score": round(score, 6),
            "threshold": round(active.model.threshold, 6),
            "is_anomalous": bool(exceeds),
            "alert_state": alert_state,
            "model_name": active.name,
            "model_version": active.version,
            "feature_set_version": FEATURE_SET_VERSION,
            "baseline": baseline,
            "top_contributors": active.model.explain(features, machine) if exceeds else [],
            "data_quality": {"valid_fraction": round(quality_fraction, 4)},
            "produced_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        }

    def _warm_up(self, active: ActiveModel, machine_id: str, state: _MachineState,
                 features: np.ndarray, exceeds: bool) -> None:
        """Onboard a machine the model has no baseline for, without retraining.

        Until enough quiet windows are collected the machine is scored against the
        fleet-wide spread. Windows that already look anomalous are left out so a
        machine that arrives faulty does not have the fault baked into its baseline.
        The learned baseline is process-local state tied to the model version.
        """
        if state.warmup_version != active.version:
            state.warmup, state.warmup_version = [], active.version
        if exceeds:
            return
        state.warmup.append(features)
        if len(state.warmup) >= self._baseline_windows:
            active.model.learn_baseline(machine_id, np.vstack(state.warmup))
            state.warmup = []
            state.policy = AlertPolicy()
            self.counters["baselines_learned"] += 1
