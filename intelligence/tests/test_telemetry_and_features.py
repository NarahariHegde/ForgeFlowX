import numpy as np

from forgeflow_intel.features.windows import FEATURE_NAMES, WINDOW_SIZE, compute_window_features
from forgeflow_intel.telemetry.quality import QualityMonitor
from forgeflow_intel.telemetry.schema import SENSORS, TelemetryReading
from forgeflow_intel.telemetry.simulator import (LABEL_DOWNTIME, SimulationConfig, simulate_fleet)

CFG = SimulationConfig(n_machines=3, days=20, seed=5, mean_days_between_faults=5.0)


def test_simulation_is_deterministic_and_labelled():
    a, b = simulate_fleet(CFG), simulate_fleet(CFG)
    for ta, tb in zip(a, b):
        np.testing.assert_array_equal(ta.values, tb.values)
        np.testing.assert_array_equal(ta.labels, tb.labels)
    events = [e for t in a for e in t.events]
    assert events, "expected injected faults"
    assert len({e.event_id for e in events}) == len(events)
    for trace in a:
        for ev in trace.events:
            assert (trace.labels[ev.start_step:ev.end_step] == ev.code).all()
            if ev.ends_in_failure:
                assert trace.labels[ev.end_step] == LABEL_DOWNTIME


def test_fault_changes_the_signal_it_models():
    trace = next(t for t in simulate_fleet(CFG) if any(e.mode == "bearing_wear" for e in t.events))
    ev = next(e for e in trace.events if e.mode == "bearing_wear")
    vib, rpm = trace.values[:, 0], trace.values[:, 4]
    running = rpm > 1500
    late = np.zeros(len(vib), bool); late[ev.end_step - 600:ev.end_step] = True
    healthy = trace.labels == 0
    assert np.nanmean(vib[late & running]) > 1.3 * np.nanmean(vib[healthy & running])


def test_feature_names_match_vector_length():
    out = compute_window_features(np.random.default_rng(0).normal(size=(WINDOW_SIZE, len(SENSORS))), 3600)
    assert out.shape == (len(FEATURE_NAMES),)


def test_batch_and_single_window_features_are_identical():
    """The training path (batched) and serving path (one window) must agree exactly."""
    rng = np.random.default_rng(1)
    windows = rng.normal(size=(50, WINDOW_SIZE, len(SENSORS)))
    windows[rng.random(windows.shape) < 0.1] = np.nan
    ends = rng.integers(0, 10**9, size=50)
    batched = compute_window_features(windows, ends)
    for i in range(len(windows)):
        np.testing.assert_array_equal(batched[i], compute_window_features(windows[i], ends[i]))


def test_features_are_robust_to_spikes_and_tolerate_missing_sensors():
    half = WINDOW_SIZE // 2
    window = np.ones((WINDOW_SIZE, len(SENSORS)))
    window[half:, 0] = 3.0         # level shift between the early and late half
    clean = dict(zip(FEATURE_NAMES, compute_window_features(window, 6 * 3600)))
    assert clean[f"{SENSORS[0]}__median_early"] == 1.0 and clean[f"{SENSORS[0]}__median_late"] == 3.0
    assert clean["hour_sin"] == 1.0 and abs(clean["hour_cos"]) < 1e-12   # 06:00 UTC

    window[2, 2] = 500.0           # an isolated spike must not move any statistic
    window[:, 1] = np.nan          # a fully missing sensor yields NaN features, not a crash
    feats = dict(zip(FEATURE_NAMES, compute_window_features(window, 6 * 3600)))
    for stat in ("median_early", "median_late", "p10", "p90"):
        assert feats[f"{SENSORS[2]}__{stat}"] == 1.0
    assert np.isnan(feats[f"{SENSORS[1]}__median_late"])
    assert abs(feats["missing_fraction"] - 1 / len(SENSORS)) < 1e-9


def _reading(seq, values, machine="M-1"):
    return TelemetryReading(machine, "plant", seq, 1000 + seq * 60, tuple(values))


def test_quality_monitor_nulls_out_of_range_and_stuck_values():
    monitor = QualityMonitor()
    values, issues = monitor.inspect(_reading(0, [900.0, 40.0, 10.0, 150.0, 1200.0]))
    assert np.isnan(values[0]) and {i.rule for i in issues} == {"out_of_range"}

    stuck_seen = False
    for seq in range(1, 15):
        values, issues = monitor.inspect(_reading(seq, [1.0 + seq * 0.01, 41.5, 10.0 + seq, 150.0 + seq, 0.0]))
        stuck_seen |= any(i.rule == "stuck_value" and i.sensor == "bearing_temp_c" for i in issues)
    assert stuck_seen and np.isnan(values[1])
    assert not np.isnan(values[4]), "a stopped spindle reading 0 rpm is not a stuck sensor"


def test_quality_monitor_drops_duplicates_and_late_readings():
    monitor = QualityMonitor()
    assert monitor.inspect(_reading(5, [1, 40, 10, 150, 1000]))[0] is not None
    assert monitor.inspect(_reading(5, [1, 40, 10, 150, 1000]))[0] is None
    assert monitor.inspect(_reading(4, [1, 40, 10, 150, 1000]))[0] is None
    assert monitor.inspect(_reading(4, [1, 40, 10, 150, 1000], machine="M-2"))[0] is not None
    assert monitor.issue_counts["duplicate_or_late"] == 2


def test_reading_event_round_trip_preserves_missing_values():
    reading = _reading(1, [1.5, float("nan"), 10.0, 150.0, 1000.0])
    back = TelemetryReading.from_event(reading.to_event())
    assert back.seq == 1 and np.isnan(back.values[1]) and back.values[0] == 1.5


def test_sequence_reset_does_not_blackhole_a_machine_and_gaps_are_counted():
    monitor = QualityMonitor()
    values = (1.0, 40.0, 10.0, 150.0, 1000.0)
    assert monitor.inspect(TelemetryReading("M-1", "plant", 900, 1000, values))[0] is not None
    # the gateway restarted: seq starts again at 0 while event time keeps moving forward
    assert monitor.inspect(TelemetryReading("M-1", "plant", 0, 1060, values))[0] is not None
    assert monitor.inspect(TelemetryReading("M-1", "plant", 5, 1120, values))[0] is not None
    assert monitor.issue_counts["sequence_gap"] == 4
    assert monitor.issue_counts["duplicate_or_late"] == 0
