"""Turn simulated traces into a windowed, labelled, time-split dataset."""
from __future__ import annotations

import hashlib
from dataclasses import dataclass

import numpy as np

from ..features.windows import MIN_VALID_FRACTION, WINDOW_SIZE, compute_window_features, valid_fraction
from ..telemetry.schema import apply_range_limits
from ..telemetry.simulator import LABEL_DOWNTIME, FaultEvent, MachineTrace


@dataclass(slots=True)
class WindowDataset:
    features: np.ndarray     # (n, n_features)
    end_ts: np.ndarray       # (n,) window end, epoch seconds
    machine: np.ndarray      # (n,) machine index
    machine_id: np.ndarray   # (n,) machine id (str)
    is_fault: np.ndarray     # (n,) bool
    event_id: np.ndarray     # (n,) fault event id or -1
    events: dict[int, FaultEvent]

    def subset(self, mask: np.ndarray) -> "WindowDataset":
        return WindowDataset(self.features[mask], self.end_ts[mask], self.machine[mask], self.machine_id[mask],
                             self.is_fault[mask], self.event_id[mask], self.events)

    def fingerprint(self) -> str:
        digest = hashlib.sha256()
        for arr in (self.features, self.end_ts, self.is_fault):
            digest.update(np.ascontiguousarray(arr).tobytes())
        return digest.hexdigest()[:16]


def build_windows(traces: list[MachineTrace], window: int = WINDOW_SIZE) -> WindowDataset:
    feats, ends, machines, names, faults, event_ids = [], [], [], [], [], []
    events: dict[int, FaultEvent] = {}
    for idx, trace in enumerate(traces):
        events.update({e.event_id: e for e in trace.events})
        n = (len(trace.ts) // window) * window
        values = apply_range_limits(trace.values[:n]).reshape(-1, window, trace.values.shape[1])
        labels = trace.labels[:n].reshape(-1, window)
        ev = trace.event_ids[:n].reshape(-1, window)
        keep = ~(labels == LABEL_DOWNTIME).any(axis=1) & (valid_fraction(values) >= MIN_VALID_FRACTION)
        window_ends = trace.ts[:n].reshape(-1, window)[keep, -1]
        feats.append(compute_window_features(values[keep], window_ends))
        ends.append(window_ends)
        names.append(np.full(int(keep.sum()), trace.machine_id))
        machines.append(np.full(int(keep.sum()), idx))
        fault = (labels[keep] > 0).mean(axis=1) > 0.5
        faults.append(fault)
        event_ids.append(np.where(fault, ev[keep].max(axis=1), -1))
    return WindowDataset(np.concatenate(feats), np.concatenate(ends), np.concatenate(machines), np.concatenate(names),
                         np.concatenate(faults), np.concatenate(event_ids), events)


@dataclass(slots=True)
class TimeSplit:
    train: WindowDataset
    validation: WindowDataset
    test: WindowDataset
    train_end_ts: int
    validation_end_ts: int


def time_split(ds: WindowDataset, train_frac: float = 0.5, validation_frac: float = 0.2) -> TimeSplit:
    """Chronological split: the model never sees anything later than what it is tested on."""
    t0, t1 = int(ds.end_ts.min()), int(ds.end_ts.max())
    train_end = t0 + int((t1 - t0) * train_frac)
    val_end = t0 + int((t1 - t0) * (train_frac + validation_frac))
    return TimeSplit(
        train=ds.subset(ds.end_ts <= train_end),
        validation=ds.subset((ds.end_ts > train_end) & (ds.end_ts <= val_end)),
        test=ds.subset(ds.end_ts > val_end),
        train_end_ts=train_end,
        validation_end_ts=val_end,
    )
