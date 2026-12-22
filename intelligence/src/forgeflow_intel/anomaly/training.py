"""Reproducible training + evaluation workflow for the machine anomaly model.

simulate → window features → chronological split, then:

  train period       fit every detector on healthy windows
  validation period  calibrate each alert threshold on healthy windows and
                     pick the champion on threshold-free ranking quality
  test period        touched last: report every detector against the baseline
                     and decide the champion's release gates

The champion is registered as a *candidate* with its model card and gate
results. Nothing here deploys a model.
"""
from __future__ import annotations

import math
from dataclasses import asdict, dataclass
from typing import Any

from .. import __version__
from ..features.windows import FEATURE_NAMES, FEATURE_SET_VERSION, WINDOW_SIZE
from ..registry.registry import ModelRegistry
from ..telemetry.simulator import SimulationConfig, simulate_fleet
from .dataset import TimeSplit, build_windows, time_split
from .detectors import BASELINE_DETECTOR, DETECTOR_FACTORIES, AnomalyModel
from .evaluation import EvaluationReport, average_precision, evaluate

MODEL_NAME = "machine-anomaly"


@dataclass(frozen=True, slots=True)
class TrainingConfig:
    simulation: SimulationConfig = SimulationConfig()
    threshold_quantile: float = 0.995
    max_false_alarms_per_machine_day: float = 0.5
    seed: int = 0


@dataclass(slots=True)
class TrainingResult:
    reports: dict[str, EvaluationReport]      # test-period results per detector
    selection_scores: dict[str, float | None]  # validation PR-AUC used to pick the champion
    models: dict[str, AnomalyModel]
    champion: str
    gates: dict[str, Any]
    split: TimeSplit
    dataset_fingerprint: str


def _json_number(value: float) -> float | None:
    return None if math.isnan(value) else value


def _gates(champion: EvaluationReport, baseline: EvaluationReport, cfg: TrainingConfig) -> dict[str, Any]:
    """Release gates on the held-out test period. A NaN metric fails its gate."""
    def check(name: str, passed: bool, value: float, reference: float) -> dict[str, Any]:
        return {"name": name, "passed": bool(passed), "value": _json_number(value),
                "reference": _json_number(reference)}
    checks = [
        check("pr_auc_not_below_baseline", champion.pr_auc >= baseline.pr_auc,
              champion.pr_auc, baseline.pr_auc),
        check("event_recall_not_below_baseline", champion.event_recall >= baseline.event_recall,
              champion.event_recall, baseline.event_recall),
        check("false_alarm_budget",
              champion.false_alarms_per_machine_day <= cfg.max_false_alarms_per_machine_day,
              champion.false_alarms_per_machine_day, cfg.max_false_alarms_per_machine_day),
    ]
    return {"passed": all(c["passed"] for c in checks), "checks": checks}


def run_training(cfg: TrainingConfig = TrainingConfig()) -> TrainingResult:
    dataset = build_windows(simulate_fleet(cfg.simulation))
    split = time_split(dataset)
    train = split.train.subset(~split.train.is_fault)
    validation = split.validation
    healthy_validation = ~validation.is_fault

    reports: dict[str, EvaluationReport] = {}
    selection: dict[str, float | None] = {}
    models: dict[str, AnomalyModel] = {}
    for name, factory in DETECTOR_FACTORIES.items():
        model = AnomalyModel.fit(factory(cfg.seed, FEATURE_NAMES), train.features, FEATURE_NAMES, train.machine_id)
        validation_scores = model.score(validation.features, validation.machine_id)
        model.calibrate(validation_scores[healthy_validation], cfg.threshold_quantile)
        selection[name] = _json_number(average_precision(validation.is_fault, validation_scores))
        models[name] = model
        reports[name] = evaluate(name, model.score(split.test.features, split.test.machine_id),
                                 model.threshold, split.test)

    # Model selection never looks at the test period. Without labelled validation faults
    # there is nothing to select on, so stay with the statistical baseline.
    scored = {name: s for name, s in selection.items() if s is not None}
    champion = max(scored, key=scored.__getitem__) if scored else BASELINE_DETECTOR
    gates = _gates(reports[champion], reports[BASELINE_DETECTOR], cfg)
    return TrainingResult(reports, selection, models, champion, gates, split, dataset.fingerprint())


def build_card(result: TrainingResult, cfg: TrainingConfig) -> dict[str, Any]:
    split = result.split
    return {
        "prediction_target": f"Is this {WINDOW_SIZE}-minute telemetry window abnormal relative to healthy "
                             "operation of the machine (unsupervised anomaly score)?",
        "detector": result.champion,
        "threshold": result.models[result.champion].threshold,
        "training_data": {
            "source": "forgeflow_intel.telemetry.simulator (synthetic, labelled)",
            "simulation": asdict(cfg.simulation),
            "fit_on": "healthy windows of the train period",
            "threshold_calibrated_on": "healthy windows of the validation period",
            "split": {"strategy": "chronological", "train_end_ts": split.train_end_ts,
                      "validation_end_ts": split.validation_end_ts,
                      "train_windows": len(split.train.features),
                      "validation_windows": len(split.validation.features),
                      "test_windows": len(split.test.features)},
        },
        "model_selection": {"strategy": "highest PR-AUC on the validation period",
                            "validation_pr_auc": result.selection_scores},
        "evaluation": {name: r.to_dict() for name, r in result.reports.items()},
        "evaluation_period": "test (later than everything used for fitting, calibration and selection)",
        "baseline": BASELINE_DETECTOR,
        "gates": result.gates,
        "lineage": {"dataset_fingerprint": result.dataset_fingerprint,
                    "feature_set_version": FEATURE_SET_VERSION, "window_size": WINDOW_SIZE,
                    "code_version": __version__, "seed": cfg.seed,
                    "threshold_quantile": cfg.threshold_quantile},
        "fallback": "If the model is unavailable, consumers fall back to static engineering "
                    "limits (machine-health-service RuleBasedAssessor); no alarm is auto-raised.",
    }


def train_and_register(registry: ModelRegistry, cfg: TrainingConfig = TrainingConfig(),
                       actor: str = "training-pipeline") -> tuple[str, TrainingResult]:
    result = run_training(cfg)
    version = registry.register(result.models[result.champion], build_card(result, cfg), actor)
    return version, result


def format_report(result: TrainingResult) -> str:
    header = (f"{'detector':<20}{'val PR-AUC':>11}{'PR-AUC':>8}{'ROC-AUC':>9}{'events':>9}{'recall':>8}"
              f"{'FA/mach-day':>13}{'lead h':>8}")
    lines = ["test-period results (val PR-AUC is the selection criterion)", header, "-" * len(header)]
    for r in result.reports.values():
        lead = "-" if r.median_lead_time_hours_before_failure is None else f"{r.median_lead_time_hours_before_failure:.1f}"
        selected = result.selection_scores[r.detector]
        lines.append(f"{r.detector:<20}{'-' if selected is None else f'{selected:.3f}':>11}"
                     f"{r.pr_auc:>8.3f}{r.roc_auc:>9.3f}"
                     f"{f'{r.events_detected}/{r.events_total}':>9}{r.event_recall:>8.2f}"
                     f"{r.false_alarms_per_machine_day:>13.3f}{lead:>8}")
    lines.append(f"fault prevalence in test windows: {result.reports[result.champion].fault_prevalence:.3f}")
    lines.append(f"champion: {result.champion}   release gates passed: {result.gates['passed']}")
    for c in result.gates["checks"]:
        lines.append(f"  gate {c['name']}: {'pass' if c['passed'] else 'FAIL'} "
                     f"(value {c['value']}, reference {c['reference']})")
    return "\n".join(lines)
