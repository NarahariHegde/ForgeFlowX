"""Anomaly detectors behind one interface, from statistical baseline to classical ML.

All detectors are unsupervised (fitted on healthy operation) and return a score
where higher means more anomalous. ``groups`` carries the machine id of each row
for detectors that keep per-asset baselines; the others ignore it.
``AnomalyModel`` wraps a fitted detector with everything serving needs:
imputation, the calibrated threshold and an explanation.
"""
from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from typing import Callable, Sequence

import numpy as np
from sklearn.ensemble import IsolationForest

from ..telemetry.schema import SENSORS

_EPS = 1e-9
Groups = Sequence[str] | np.ndarray | None


def _robust_center_scale(x: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    center = np.median(x, axis=0)
    mad = np.median(np.abs(x - center), axis=0)
    # Fall back to the standard deviation where MAD collapses (near-constant columns).
    return center, np.where(mad > _EPS, 1.4826 * mad, x.std(axis=0) + _EPS)


class AnomalyDetector(ABC):
    name: str

    @abstractmethod
    def fit(self, x: np.ndarray, groups: Groups = None) -> "AnomalyDetector": ...

    @abstractmethod
    def score(self, x: np.ndarray, groups: Groups = None) -> np.ndarray:
        """Anomaly score per row; higher = more anomalous."""

    def contributions(self, x: np.ndarray, groups: Groups = None) -> list[tuple[str, float]] | None:
        """Optional detector-specific explanation for one row: (name, signed deviation)."""
        return None

    def has_baseline(self, group: str) -> bool:
        """Whether this machine is scored against its own baseline. Detectors without
        per-machine baselines have nothing to learn, so they answer True."""
        return True

    def learn_baseline(self, group: str, x: np.ndarray) -> None:
        """Learn a per-machine baseline from healthy windows (no-op by default)."""


class RobustZScoreDetector(AnomalyDetector):
    """Baseline: largest per-feature robust z-score (median / MAD). Univariate by design."""
    name = "robust_zscore"

    def fit(self, x, groups=None):
        self.center_, self.scale_ = _robust_center_scale(x)
        return self

    def z(self, x):
        return (x - self.center_) / self.scale_

    def score(self, x, groups=None):
        return np.abs(self.z(x)).max(axis=1)


class PCAReconstructionDetector(AnomalyDetector):
    """Multivariate: distance from the healthy correlation structure (SPE + Hotelling T²)."""
    name = "pca_reconstruction"

    def __init__(self, explained_variance: float = 0.95) -> None:
        self.explained_variance = explained_variance

    def fit(self, x, groups=None):
        self.mean_ = x.mean(axis=0)
        self.std_ = x.std(axis=0) + _EPS
        z = (x - self.mean_) / self.std_
        _, s, vt = np.linalg.svd(z, full_matrices=False)
        var = s**2 / (len(z) - 1)
        k = int(np.searchsorted(np.cumsum(var) / var.sum(), self.explained_variance) + 1)
        self.components_ = vt[:k]
        self.component_var_ = var[:k]
        spe, t2 = self._statistics(z)
        self.spe_scale_ = spe.mean() + _EPS
        self.t2_scale_ = t2.mean() + _EPS
        return self

    def _statistics(self, z):
        proj = z @ self.components_.T
        residual = z - proj @ self.components_
        return (residual**2).sum(axis=1), (proj**2 / self.component_var_).sum(axis=1)

    def score(self, x, groups=None):
        spe, t2 = self._statistics((x - self.mean_) / self.std_)
        return spe / self.spe_scale_ + t2 / self.t2_scale_


class IsolationForestDetector(AnomalyDetector):
    name = "isolation_forest"

    def __init__(self, n_estimators: int = 200, seed: int = 0) -> None:
        self.n_estimators = n_estimators
        self.seed = seed

    def fit(self, x, groups=None):
        self.forest_ = IsolationForest(
            n_estimators=self.n_estimators, random_state=self.seed, n_jobs=1
        ).fit(x)
        return self

    def score(self, x, groups=None):
        return -self.forest_.score_samples(x)


class RegimeResidualDetector(AnomalyDetector):
    """Operating-regime normalisation: is each sensor where the *other* sensors say it should be?

    For every sensor a ridge regression predicts its latest level from the other
    sensors (the load/regime proxies), their short history and time of day, fitted
    on healthy data. The score is the largest standardised residual.

    Machines differ slightly from unit to unit, so a machine with enough history is
    judged against its own baseline (a per-machine residual offset and the tight
    within-machine spread). A machine without a baseline is judged against the
    fleet-wide spread instead - less sensitive, but it cannot mistake ordinary unit
    variation for a fault - until ``learn_baseline`` gives it one.
    """
    name = "regime_residual"
    TARGET_STAT = "median_late"

    def __init__(self, feature_names: Sequence[str], ridge: float = 1e-3, min_machine_rows: int = 50) -> None:
        self.feature_names = tuple(feature_names)
        self.ridge = ridge
        self.min_machine_rows = min_machine_rows
        self._targets = [self.feature_names.index(f"{s}__{self.TARGET_STAT}") for s in SENSORS]
        # A sensor's own statistics are excluded from its regressors: they would carry the fault.
        self._regressors = [
            [i for i, n in enumerate(self.feature_names)
             if not n.startswith(f"{s}__") and n != "missing_fraction"]
            for s in SENSORS
        ]

    def _raw_residuals(self, x: np.ndarray) -> np.ndarray:
        out = np.empty((len(x), len(SENSORS)))
        for j, (target, cols) in enumerate(zip(self._targets, self._regressors)):
            z = (x[:, cols] - self.x_mean_[j]) / self.x_std_[j]
            out[:, j] = x[:, target] - (z @ self.coef_[j] + self.intercept_[j])
        return out

    def has_baseline(self, group: str) -> bool:
        return str(group) in self.machine_offset_

    def learn_baseline(self, group: str, x: np.ndarray) -> None:
        """Give one machine its own baseline from windows of its healthy operation."""
        self.machine_offset_[str(group)] = np.median(self._raw_residuals(x), axis=0)

    def fit(self, x, groups=None):
        self.x_mean_, self.x_std_, self.coef_, self.intercept_ = [], [], [], []
        for target, cols in zip(self._targets, self._regressors):
            mean, std = x[:, cols].mean(axis=0), x[:, cols].std(axis=0) + _EPS
            z = (x[:, cols] - mean) / std
            y = x[:, target]
            gram = z.T @ z + self.ridge * len(z) * np.eye(z.shape[1])
            self.coef_.append(np.linalg.solve(gram, z.T @ (y - y.mean())))
            self.intercept_.append(y.mean())
            self.x_mean_.append(mean)
            self.x_std_.append(std)
        residuals = self._raw_residuals(x)
        self.machine_offset_: dict[str, np.ndarray] = {}
        if groups is not None:
            groups = np.asarray(groups).astype(str)
            for g in np.unique(groups):
                rows = groups == g
                if rows.sum() >= self.min_machine_rows:
                    self.machine_offset_[str(g)] = np.median(residuals[rows], axis=0)
        self.fleet_center_, self.fleet_scale_ = _robust_center_scale(residuals)
        if self.machine_offset_:
            known = np.array([g in self.machine_offset_ for g in groups])
            offsets = np.vstack([self.machine_offset_[g] for g in groups[known]])
            self.center_, self.scale_ = _robust_center_scale(residuals[known] - offsets)
        else:
            self.center_, self.scale_ = self.fleet_center_, self.fleet_scale_
        return self

    def z(self, x, groups=None):
        residuals = self._raw_residuals(x)
        out = (residuals - self.fleet_center_) / self.fleet_scale_
        if groups is not None:
            for i, g in enumerate(groups):
                offset = self.machine_offset_.get(str(g))
                if offset is not None:
                    out[i] = (residuals[i] - offset - self.center_) / self.scale_
        return out

    def score(self, x, groups=None):
        return np.abs(self.z(x, groups)).max(axis=1)

    def contributions(self, x, groups=None):
        z = self.z(x[:1], None if groups is None else groups[:1])[0]
        return [(f"{s}__vs_expected_for_regime", float(v)) for s, v in zip(SENSORS, z)]


# Factory registry: experiments and configs refer to detectors by name.
DETECTOR_FACTORIES: dict[str, Callable[[int, Sequence[str]], AnomalyDetector]] = {
    RobustZScoreDetector.name: lambda seed, names: RobustZScoreDetector(),
    PCAReconstructionDetector.name: lambda seed, names: PCAReconstructionDetector(),
    IsolationForestDetector.name: lambda seed, names: IsolationForestDetector(seed=seed),
    RegimeResidualDetector.name: lambda seed, names: RegimeResidualDetector(names),
}
BASELINE_DETECTOR = RobustZScoreDetector.name


@dataclass(slots=True)
class AnomalyModel:
    """A deployable unit: fitted detector + imputation + threshold + explanation stats."""
    detector: AnomalyDetector
    feature_names: tuple[str, ...]
    impute_values: np.ndarray
    threshold: float = float("inf")
    explainer: RobustZScoreDetector = field(default_factory=RobustZScoreDetector)

    @staticmethod
    def fit(detector: AnomalyDetector, x: np.ndarray, feature_names: tuple[str, ...],
            groups: Groups = None) -> "AnomalyModel":
        impute = np.nanmedian(x, axis=0)
        impute = np.where(np.isnan(impute), 0.0, impute)
        filled = np.where(np.isnan(x), impute, x)
        detector.fit(filled, groups)
        return AnomalyModel(detector, feature_names, impute,
                            explainer=RobustZScoreDetector().fit(filled))

    def _fill(self, x: np.ndarray) -> np.ndarray:
        x = np.atleast_2d(np.asarray(x, dtype=float))
        if x.shape[1] != len(self.feature_names):
            raise ValueError(f"expected {len(self.feature_names)} features, got {x.shape[1]}")
        return np.where(np.isnan(x), self.impute_values, x)

    def score(self, x: np.ndarray, groups: Groups = None) -> np.ndarray:
        return self.detector.score(self._fill(x), groups)

    def has_baseline(self, machine_id: str) -> bool:
        return self.detector.has_baseline(machine_id)

    def learn_baseline(self, machine_id: str, features: np.ndarray) -> None:
        self.detector.learn_baseline(machine_id, self._fill(features))

    def calibrate(self, healthy_scores: np.ndarray, quantile: float) -> float:
        """Set the alert threshold from held-out healthy scores (never from the test period)."""
        self.threshold = float(np.quantile(healthy_scores, quantile))
        return self.threshold

    def explain(self, features: np.ndarray, groups: Groups = None, top_k: int = 3) -> list[dict[str, float | str]]:
        """What deviates most from healthy behaviour, as signed robust z-scores."""
        filled = self._fill(features)
        pairs = self.detector.contributions(filled, groups)
        if pairs is None:
            pairs = list(zip(self.feature_names, self.explainer.z(filled)[0]))
        pairs = sorted(pairs, key=lambda p: -abs(p[1]))[:top_k]
        return [{"feature": name, "robust_z": round(float(z), 2)} for name, z in pairs]
