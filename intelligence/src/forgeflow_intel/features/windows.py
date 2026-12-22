"""Temporal window features — the single implementation for training AND serving.

``compute_window_features`` is vectorised over leading dimensions, so offline
training passes (n_windows, W, S) and the online scorer passes (W, S) through
exactly the same code. That is the platform's guard against training-serving
skew. Every feature only looks at readings inside its own (past) window, so no
future information can leak into a prediction.

Statistics are order statistics (medians, percentiles) rather than means and
extremes: isolated sensor spikes that survive range checks must not move a
feature. Early/late half-window medians give models the short history they need
for lagging signals such as temperature; the time-of-day terms stand in for the
ambient-temperature cycle, which the machines have no sensor for.
"""
from __future__ import annotations

import warnings

import numpy as np

from ..telemetry.schema import SENSORS

FEATURE_SET_VERSION = "machine-window-v2"
WINDOW_SIZE = 30            # readings per tumbling window (30 min at 1 reading/min)
MIN_VALID_FRACTION = 0.7    # below this a window is "insufficient data", not scored

_STATS = ("median_early", "median_late", "p10", "p90")
FEATURE_NAMES: tuple[str, ...] = tuple(
    f"{sensor}__{stat}" for stat in _STATS for sensor in SENSORS
) + ("hour_sin", "hour_cos", "missing_fraction")


def compute_window_features(window: np.ndarray, end_ts: np.ndarray | int) -> np.ndarray:
    """Map telemetry windows (..., W, n_sensors) ending at ``end_ts`` (epoch s) to (..., n_features)."""
    window = np.asarray(window, dtype=float)
    half = window.shape[-2] // 2
    with warnings.catch_warnings():
        warnings.simplefilter("ignore", category=RuntimeWarning)  # all-NaN slices → NaN features
        early = np.nanmedian(window[..., :half, :], axis=-2)
        late = np.nanmedian(window[..., half:, :], axis=-2)
        p10 = np.nanpercentile(window, 10, axis=-2)
        p90 = np.nanpercentile(window, 90, axis=-2)
    angle = 2.0 * np.pi * (np.asarray(end_ts, dtype=float) % 86_400) / 86_400
    missing = 1.0 - (~np.isnan(window)).mean(axis=(-2, -1))
    return np.concatenate(
        [early, late, p10, p90, np.sin(angle)[..., None], np.cos(angle)[..., None], missing[..., None]],
        axis=-1)


def valid_fraction(window: np.ndarray) -> np.ndarray:
    return (~np.isnan(np.asarray(window, dtype=float))).mean(axis=(-2, -1))
