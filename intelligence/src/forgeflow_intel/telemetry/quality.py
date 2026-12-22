"""Sensor data-quality monitoring for the streaming path.

Rules form a small chain: each inspects a reading, may invalidate individual
sensor values (set to NaN) and reports the issues it found. Invalidated values
flow on as "missing", which the feature layer already understands, so bad
sensor data degrades a prediction's confidence instead of faking a machine fault.
"""
from __future__ import annotations

from abc import ABC, abstractmethod
from collections import Counter
from dataclasses import dataclass

import numpy as np

from .schema import SENSORS, TelemetryReading, apply_range_limits


@dataclass(frozen=True, slots=True)
class QualityIssue:
    rule: str
    sensor: str


class QualityRule(ABC):
    name: str

    @abstractmethod
    def check(self, machine_id: str, values: np.ndarray) -> tuple[np.ndarray, list[str]]:
        """Return (possibly corrected values, names of sensors this rule invalidated)."""


class RangeRule(QualityRule):
    name = "out_of_range"

    def check(self, machine_id, values):
        cleaned = apply_range_limits(values)
        bad = np.isnan(cleaned) & ~np.isnan(values)
        return cleaned, [SENSORS[i] for i in np.flatnonzero(bad)]


class StuckSensorRule(QualityRule):
    """Flags a sensor repeating the exact same non-zero value (frozen transmitter)."""
    name = "stuck_value"

    def __init__(self, max_repeats: int = 10) -> None:
        self._max = max_repeats
        self._last: dict[str, np.ndarray] = {}
        self._runs: dict[str, np.ndarray] = {}

    def check(self, machine_id, values):
        last = self._last.get(machine_id)
        runs = self._runs.setdefault(machine_id, np.zeros(len(SENSORS), dtype=int))
        if last is not None:
            with np.errstate(invalid="ignore"):
                same = (values == last) & (values != 0.0)
            runs[:] = np.where(same, runs + 1, 0)
        self._last[machine_id] = values.copy()
        stuck = runs >= self._max
        cleaned = values.copy()
        cleaned[stuck] = np.nan
        return cleaned, [SENSORS[i] for i in np.flatnonzero(stuck)]


class QualityMonitor:
    """Applies the rule chain and guards per-machine ordering (drops duplicates/late data).

    Ordering is judged on event time, not on the sequence number: a gateway restart
    resets ``seq`` and must not make the platform discard a machine forever. The
    sequence number is only used to count readings lost in transport.
    """

    def __init__(self, rules: list[QualityRule] | None = None) -> None:
        self._rules = rules if rules is not None else [RangeRule(), StuckSensorRule()]
        self._last: dict[str, tuple[int, int]] = {}   # machine → (event time, seq)
        self.issue_counts: Counter[str] = Counter()

    def inspect(self, reading: TelemetryReading) -> tuple[np.ndarray | None, list[QualityIssue]]:
        """Return cleaned sensor values, or ``None`` if the reading must be discarded."""
        last = self._last.get(reading.machine_id)
        if last is not None:
            if reading.ts <= last[0]:
                self.issue_counts["duplicate_or_late"] += 1
                return None, [QualityIssue("duplicate_or_late", "*")]
            if reading.seq > last[1] + 1:
                self.issue_counts["sequence_gap"] += reading.seq - last[1] - 1
        self._last[reading.machine_id] = (reading.ts, reading.seq)

        values = np.asarray(reading.values, dtype=float)
        issues: list[QualityIssue] = [
            QualityIssue("missing", SENSORS[i]) for i in np.flatnonzero(np.isnan(values))
        ]
        for rule in self._rules:
            values, sensors = rule.check(reading.machine_id, values)
            issues.extend(QualityIssue(rule.name, s) for s in sensors)
        for issue in issues:
            self.issue_counts[issue.rule] += 1
        return values, issues
