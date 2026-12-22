import numpy as np
import pytest

from forgeflow_intel.anomaly.alerting import ALARM, NORMAL, SUSPECT, AlertPolicy
from forgeflow_intel.anomaly.detectors import BASELINE_DETECTOR
from forgeflow_intel.anomaly.evaluation import average_precision, roc_auc
from forgeflow_intel.anomaly.training import build_card, run_training
from forgeflow_intel.registry.registry import ModelRegistry, RegistryError


def test_ranking_metrics_on_known_cases():
    y = np.array([0, 0, 1, 1])
    assert roc_auc(y, np.array([0.1, 0.2, 0.8, 0.9])) == 1.0
    assert roc_auc(y, np.array([0.9, 0.8, 0.2, 0.1])) == 0.0
    assert roc_auc(y, np.array([0.5, 0.5, 0.5, 0.5])) == 0.5
    assert average_precision(y, np.array([0.1, 0.2, 0.8, 0.9])) == 1.0
    assert average_precision(np.array([1, 0, 1, 0]), np.array([0.9, 0.8, 0.7, 0.1])) == pytest.approx((1 + 2 / 3) / 2)


def test_alert_policy_requires_persistence():
    policy = AlertPolicy(m=2, n=3)
    assert [policy.update(x) for x in (False, True, False, True, True, False, False)] == \
        [NORMAL, SUSPECT, NORMAL, ALARM, ALARM, ALARM, NORMAL]


def test_split_is_chronological_and_fit_excludes_later_data(training_result):
    split = training_result.split
    assert split.train.end_ts.max() <= split.train_end_ts < split.validation.end_ts.min()
    assert split.validation.end_ts.max() <= split.validation_end_ts < split.test.end_ts.min()
    assert split.test.is_fault.any(), "test period must contain faults to be meaningful"


def test_training_is_reproducible(training_result, small_config):
    again = run_training(small_config)
    assert again.dataset_fingerprint == training_result.dataset_fingerprint
    for name, report in training_result.reports.items():
        assert again.reports[name].to_dict() == report.to_dict()


def test_multivariate_model_beats_statistical_baseline(training_result):
    baseline = training_result.reports[BASELINE_DETECTOR]
    best = max(training_result.reports.values(), key=lambda r: r.pr_auc)
    assert best.detector != BASELINE_DETECTOR
    assert best.pr_auc > baseline.pr_auc
    assert best.pr_auc > 2 * best.fault_prevalence, "must be far better than random ranking"


def test_registry_gates_promotion_rollback_and_integrity(tmp_path, training_result, small_config):
    registry = ModelRegistry(tmp_path, "machine-anomaly")
    card = build_card(training_result, small_config)
    model = training_result.models[training_result.champion]

    failing = registry.register(model, {**card, "gates": {"passed": False, "checks": [
        {"name": "false_alarm_budget", "passed": False}]}}, "ci")
    with pytest.raises(RegistryError, match="false_alarm_budget"):
        registry.promote(failing, "alice", "try")
    assert registry.production_version() is None, "registering must never deploy"

    passing = {**card, "gates": {"passed": True, "checks": []}}
    v1 = registry.register(model, passing, "ci")
    v2 = registry.register(model, passing, "ci")
    assert v1 != v2
    with pytest.raises(RegistryError, match="approver"):
        registry.promote(v1, " ", "no identity")
    registry.promote(v1, "alice", "initial release")
    registry.promote(v2, "bob", "improved")
    assert registry.production_version() == v2
    assert registry.rollback("carol", "regression in plant-north") == v1
    assert [h["action"] for h in registry.history()][-3:] == ["promote", "promote", "rollback"]
    assert registry.history()[-1]["actor"] == "carol"

    loaded = registry.load()
    assert loaded.version == v1 and loaded.card["lineage"]["feature_set_version"]
    artifact = tmp_path / "machine-anomaly" / "versions" / v1 / "model.joblib"
    artifact.write_bytes(artifact.read_bytes() + b"x")
    with pytest.raises(RegistryError, match="checksum"):
        registry.load()
