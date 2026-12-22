"""Evaluation that separates prediction quality from operational impact.

Window-level ranking metrics (PR-AUC, ROC-AUC) say how well scores separate
faulty from healthy windows. Event-level metrics say what a maintenance planner
experiences: which faults raised an alarm, how early, and how many false alarms
they had to triage per machine-day.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass

import numpy as np

from ..features.windows import WINDOW_SIZE
from ..telemetry.simulator import STEP_SECONDS
from .alerting import ALARM, AlertPolicy
from .dataset import WindowDataset


def roc_auc(y: np.ndarray, scores: np.ndarray) -> float:
    """Rank-based AUC (Mann–Whitney U) with average ranks for ties."""
    y = np.asarray(y, dtype=bool)
    pos, neg = int(y.sum()), int((~y).sum())
    if pos == 0 or neg == 0:
        return float("nan")
    order = np.argsort(scores, kind="mergesort")
    sorted_scores = scores[order]
    ranks = np.empty(len(scores))
    boundaries = np.flatnonzero(np.diff(sorted_scores)) + 1
    starts = np.concatenate([[0], boundaries])
    stops = np.concatenate([boundaries, [len(scores)]])
    for a, b in zip(starts, stops):
        ranks[order[a:b]] = (a + b + 1) / 2.0
    return float((ranks[y].sum() - pos * (pos + 1) / 2.0) / (pos * neg))


def average_precision(y: np.ndarray, scores: np.ndarray) -> float:
    """Area under the precision-recall curve (step interpolation)."""
    y = np.asarray(y, dtype=bool)
    if y.sum() == 0:
        return float("nan")
    order = np.argsort(-scores, kind="mergesort")
    hits = y[order]
    tp = np.cumsum(hits)
    precision = tp / np.arange(1, len(hits) + 1)
    return float(precision[hits].sum() / y.sum())


@dataclass(frozen=True, slots=True)
class EvaluationReport:
    detector: str
    threshold: float
    pr_auc: float
    roc_auc: float
    fault_prevalence: float
    events_total: int
    events_detected: int
    event_recall: float
    false_alarms_per_machine_day: float
    median_lead_time_hours_before_failure: float | None
    test_windows: int

    def to_dict(self) -> dict:
        """JSON-safe view: undefined metrics (NaN) become null instead of invalid JSON."""
        return {k: (None if isinstance(v, float) and np.isnan(v) else v) for k, v in asdict(self).items()}


def evaluate(detector_name: str, scores: np.ndarray, threshold: float, test: WindowDataset,
             policy_factory=AlertPolicy) -> EvaluationReport:
    alarm = np.zeros(len(scores), dtype=bool)
    false_alarm_episodes = 0
    machine_days = 0.0
    for m in np.unique(test.machine):
        idx = np.flatnonzero(test.machine == m)
        idx = idx[np.argsort(test.end_ts[idx])]
        policy = policy_factory()
        previous = False
        for i in idx:
            alarm[i] = policy.update(scores[i] > threshold) == ALARM
            if alarm[i] and not previous and not test.is_fault[i]:
                false_alarm_episodes += 1
            previous = alarm[i]
        machine_days += len(idx) * WINDOW_SIZE * STEP_SECONDS / 86_400

    event_ids = [e for e in np.unique(test.event_id) if e >= 0]
    detected = 0
    lead_times: list[float] = []
    for e in event_ids:
        hit = alarm & (test.event_id == e)
        if hit.any():
            detected += 1
            event = test.events[int(e)]
            if event.ends_in_failure:
                # the last fault window of a failing mode ends at the failure instant
                failure_ts = test.end_ts[test.event_id == e].max()
                lead_times.append((failure_ts - test.end_ts[hit].min()) / 3600.0)

    return EvaluationReport(
        detector=detector_name,
        threshold=float(threshold),
        pr_auc=average_precision(test.is_fault, scores),
        roc_auc=roc_auc(test.is_fault, scores),
        fault_prevalence=float(test.is_fault.mean()),
        events_total=len(event_ids),
        events_detected=detected,
        event_recall=detected / len(event_ids) if event_ids else float("nan"),
        false_alarms_per_machine_day=false_alarm_episodes / machine_days if machine_days else float("nan"),
        median_lead_time_hours_before_failure=float(np.median(lead_times)) if lead_times else None,
        test_windows=len(scores),
    )
