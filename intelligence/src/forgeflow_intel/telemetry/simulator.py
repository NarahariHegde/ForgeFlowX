"""Deterministic multivariate machine telemetry simulator with labelled faults.

The simulator stands in for real plant data until a historian is connected. It
models load-driven sensor coupling (so univariate thresholds are genuinely
weak), gradual and abrupt machine faults, and sensor-level data errors.
Fault behaviours are strategies: adding a fault mode is adding one class.
"""
from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field

import numpy as np

from .schema import SENSORS

STEP_SECONDS = 60
STEPS_PER_DAY = 86_400 // STEP_SECONDS

LABEL_HEALTHY = 0
LABEL_DOWNTIME = -1  # machine stopped for repair: excluded from training and evaluation


@dataclass(slots=True)
class FaultEffect:
    """Multiplicative/additive distortions a fault applies to the healthy signals."""
    vib_mult: np.ndarray
    temp_offset: np.ndarray
    pressure_mult: np.ndarray
    current_mult: np.ndarray

    @staticmethod
    def neutral(n: int) -> "FaultEffect":
        return FaultEffect(np.ones(n), np.zeros(n), np.ones(n), np.ones(n))


class FaultMode(ABC):
    """Strategy describing how one failure mode develops over its lifetime."""
    code: int
    name: str
    ends_in_failure: bool = False

    @abstractmethod
    def duration_steps(self, rng: np.random.Generator) -> int: ...

    @abstractmethod
    def apply(self, effect: FaultEffect, sl: slice, progress: np.ndarray, load: np.ndarray) -> None:
        """Mutate ``effect`` over ``sl``; ``progress`` runs 0→1 across the fault."""


class BearingWear(FaultMode):
    code, name, ends_in_failure = 1, "bearing_wear", True

    def duration_steps(self, rng):
        return int(rng.uniform(3.0, 6.0) * STEPS_PER_DAY)

    def apply(self, effect, sl, progress, load):
        severity = (np.exp(3.0 * progress) - 1.0) / (np.e**3 - 1.0)  # slow start, fast end
        effect.vib_mult[sl] *= 1.0 + 0.9 * severity
        effect.temp_offset[sl] += 10.0 * severity


class CoolingLoss(FaultMode):
    code, name = 2, "cooling_loss"

    def duration_steps(self, rng):
        return int(rng.uniform(8.0, 24.0) * 60)

    def apply(self, effect, sl, progress, load):
        severity = np.minimum(1.0, progress * 4.0)
        effect.temp_offset[sl] += 14.0 * severity * (0.3 + 0.7 * load)


class HydraulicLeak(FaultMode):
    code, name = 3, "hydraulic_leak"

    def duration_steps(self, rng):
        return int(rng.uniform(1.0, 3.0) * STEPS_PER_DAY)

    def apply(self, effect, sl, progress, load):
        effect.pressure_mult[sl] *= 1.0 - 0.22 * progress
        effect.current_mult[sl] *= 1.0 + 0.08 * progress


FAULT_MODES: tuple[FaultMode, ...] = (BearingWear(), CoolingLoss(), HydraulicLeak())
FAULT_NAMES = {m.code: m.name for m in FAULT_MODES}


@dataclass(frozen=True, slots=True)
class FaultEvent:
    event_id: int
    machine_id: str
    mode: str
    code: int
    start_step: int
    end_step: int            # exclusive; for failing modes this is the failure instant
    ends_in_failure: bool


@dataclass(frozen=True, slots=True)
class SimulationConfig:
    n_machines: int = 16
    days: int = 40
    seed: int = 7
    start_ts: int = 1_767_225_600           # 2026-01-01T00:00:00Z
    mean_days_between_faults: float = 12.0
    fault_free_days: float = 2.0
    dropout_rate: float = 0.002
    spike_rate: float = 0.0005
    facilities: tuple[str, ...] = ("plant-north", "plant-south")
    machine_prefix: str = "M"


@dataclass(slots=True)
class MachineTrace:
    machine_id: str
    facility_id: str
    ts: np.ndarray        # (n,) epoch seconds
    values: np.ndarray    # (n, n_sensors), NaN = missing
    labels: np.ndarray    # (n,) fault code, 0 healthy, -1 downtime
    event_ids: np.ndarray  # (n,) id of the active fault event, -1 if none
    events: list[FaultEvent] = field(default_factory=list)


def _load_profile(n: int, rng: np.random.Generator) -> np.ndarray:
    """Job-block utilisation in [0, 1] with quieter nights, low-pass filtered."""
    target = np.zeros(n)
    i = 0
    while i < n:
        block = int(rng.integers(20, 180))
        hour = (i % STEPS_PER_DAY) / 60.0
        idle_prob = 0.85 if (hour >= 22 or hour < 6) else 0.15
        target[i:i + block] = 0.0 if rng.random() < idle_prob else rng.uniform(0.35, 1.0)
        i += block
    load = np.empty(n)
    acc = 0.0
    for k in range(n):
        acc += 0.3 * (target[k] - acc)
        load[k] = acc
    load[load < 0.02] = 0.0
    return load


def _schedule_faults(machine_id: str, n: int, cfg: SimulationConfig,
                     rng: np.random.Generator, next_event_id: int) -> list[FaultEvent]:
    events: list[FaultEvent] = []
    t = int(cfg.fault_free_days * STEPS_PER_DAY)
    while True:
        t += int(rng.exponential(cfg.mean_days_between_faults) * STEPS_PER_DAY)
        mode = FAULT_MODES[int(rng.integers(len(FAULT_MODES)))]
        end = t + mode.duration_steps(rng)
        if end >= n:
            return events
        events.append(FaultEvent(next_event_id + len(events), machine_id, mode.name,
                                 mode.code, t, end, mode.ends_in_failure))
        downtime = int(rng.uniform(4, 8) * 60) if mode.ends_in_failure else 0
        t = end + downtime + STEPS_PER_DAY // 2  # run-in period after repair


def simulate_machine(index: int, cfg: SimulationConfig, next_event_id: int = 0) -> MachineTrace:
    rng = np.random.default_rng([cfg.seed, index])
    n = cfg.days * STEPS_PER_DAY
    machine_id = f"{cfg.machine_prefix}-{index + 1:03d}"
    facility = cfg.facilities[index % len(cfg.facilities)]

    load = _load_profile(n, rng)
    events = _schedule_faults(machine_id, n, cfg, rng, next_event_id)

    effect = FaultEffect.neutral(n)
    labels = np.zeros(n, dtype=np.int8)
    event_ids = np.full(n, -1, dtype=np.int32)
    modes = {m.code: m for m in FAULT_MODES}
    for ev in events:
        sl = slice(ev.start_step, ev.end_step)
        length = ev.end_step - ev.start_step
        modes[ev.code].apply(effect, sl, np.linspace(0.0, 1.0, length), load[sl])
        labels[sl] = ev.code
        event_ids[sl] = ev.event_id
        if ev.ends_in_failure:
            down = slice(ev.end_step, min(n, ev.end_step + int(rng.uniform(4, 8) * 60)))
            load[down] = 0.0
            labels[down] = LABEL_DOWNTIME

    unit = rng.normal(1.0, 0.03, size=len(SENSORS))  # unit-to-unit variation
    steps = np.arange(n)
    ambient = 22.0 + 4.0 * np.sin(2 * np.pi * (steps % STEPS_PER_DAY) / STEPS_PER_DAY - 2.0)
    running = load > 0

    vibration = (0.05 + running * (0.8 + 1.6 * load)) * unit[0] * effect.vib_mult
    vibration += rng.normal(0, 0.06, n) * (0.2 + running)
    target_temp = ambient + 35.0 * load * unit[1] + effect.temp_offset
    temp = np.empty(n)
    acc = target_temp[0]
    for k in range(n):  # first-order thermal lag
        acc += 0.08 * (target_temp[k] - acc)
        temp[k] = acc
    temp += rng.normal(0, 0.35, n)
    current = (0.6 + running * (3.4 + 18.0 * load)) * unit[2] * effect.current_mult
    current += rng.normal(0, 0.25, n)
    pressure = (150.0 + 10.0 * load) * unit[3] * effect.pressure_mult + rng.normal(0, 1.2, n)
    rpm = running * (600.0 + 2400.0 * load) * unit[4] + running * rng.normal(0, 15.0, n)

    values = np.column_stack([vibration, temp, current, pressure, rpm])
    values[:, [0, 2, 4]] = np.maximum(values[:, [0, 2, 4]], 0.0)

    # Sensor-level data errors: these are data-quality problems, not machine faults.
    spikes = rng.random(values.shape) < cfg.spike_rate
    values[spikes] *= 40.0
    values[rng.random(values.shape) < cfg.dropout_rate] = np.nan

    ts = cfg.start_ts + steps.astype(np.int64) * STEP_SECONDS
    return MachineTrace(machine_id, facility, ts, values, labels, event_ids, events)


def simulate_fleet(cfg: SimulationConfig) -> list[MachineTrace]:
    traces: list[MachineTrace] = []
    next_id = 0
    for i in range(cfg.n_machines):
        trace = simulate_machine(i, cfg, next_id)
        next_id += len(trace.events)
        traces.append(trace)
    return traces
