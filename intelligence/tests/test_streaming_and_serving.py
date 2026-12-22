import json
from datetime import datetime, timezone

import numpy as np
import pytest
from fastapi.testclient import TestClient

from forgeflow_intel.anomaly.training import build_card
from forgeflow_intel.features.windows import WINDOW_SIZE, compute_window_features
from forgeflow_intel.registry.registry import ModelRegistry
from forgeflow_intel.serving.app import create_app
from forgeflow_intel.streaming.kafka_io import security_config
from forgeflow_intel.streaming.pipeline import ActiveModel, ScoringPipeline
from forgeflow_intel.streaming.ports import Message, ScoringWorker
from forgeflow_intel.telemetry.schema import SENSORS, TelemetryReading, apply_range_limits
from forgeflow_intel.telemetry.simulator import SimulationConfig, simulate_fleet


class FakeSource:
    def __init__(self, messages):
        self.pending, self.commits = list(messages), 0

    def poll_batch(self, max_messages, timeout_s):
        batch, self.pending = self.pending[:max_messages], self.pending[max_messages:]
        return batch

    def commit(self):
        self.commits += 1


class FakeSink:
    def __init__(self):
        self.published, self.flushed, self.log = [], 0, []

    def publish(self, topic, key, value):
        self.published.append((topic, key, value))
        self.log.append("publish")

    def flush(self):
        self.flushed += 1
        self.log.append("flush")


@pytest.fixture(scope="module")
def active(training_result):
    return ActiveModel("machine-anomaly", "v-test", training_result.models[training_result.champion])


@pytest.fixture(scope="module")
def unseen_trace():
    cfg = SimulationConfig(n_machines=2, days=12, seed=99, mean_days_between_faults=4.0,
                           machine_prefix="NEW")  # machines the trained model has never seen
    return next(t for t in simulate_fleet(cfg) if t.events)


def _events(trace, start, stop):
    return [TelemetryReading(trace.machine_id, trace.facility_id, k, int(trace.ts[k]),
                             tuple(float(v) for v in trace.values[k])).to_event()
            for k in range(start, stop)]


def test_online_scores_match_offline_scores(active, unseen_trace):
    """Training-serving skew check: the stream must reproduce the batch computation."""
    pipeline = ScoringPipeline(lambda: active)
    n = 40 * WINDOW_SIZE
    online = [p for e in _events(unseen_trace, 0, n) if (p := pipeline.process(e))]
    windows = apply_range_limits(unseen_trace.values[:n]).reshape(-1, WINDOW_SIZE, len(SENSORS))
    ends = unseen_trace.ts[:n].reshape(-1, WINDOW_SIZE)[:, -1]
    offline = active.model.score(compute_window_features(windows, ends), [unseen_trace.machine_id] * 40)
    assert len(online) == len(offline) == 40
    # events carry 4-decimal sensor values, hence the tolerance
    np.testing.assert_allclose([p["score"] for p in online], offline, rtol=2e-2, atol=2e-2)


def test_fault_raises_alarm_with_explanation_and_healthy_period_stays_quiet(active, unseen_trace):
    ev = unseen_trace.events[0]
    pipeline = ScoringPipeline(lambda: active)
    healthy = [p for e in _events(unseen_trace, 0, ev.start_step - ev.start_step % WINDOW_SIZE)
               if (p := pipeline.process(e))]
    faulty = [p for e in _events(unseen_trace, ev.start_step - ev.start_step % WINDOW_SIZE, ev.end_step)
              if (p := pipeline.process(e))]
    assert sum(p["alert_state"] == "alarm" for p in healthy) / len(healthy) < 0.02
    # a never-seen machine starts on the fleet baseline and earns its own after a quiet day
    assert healthy[0]["baseline"] == "fleet" and healthy[-1]["baseline"] == "machine"
    assert pipeline.counters["baselines_learned"] == 1
    alarms = [p for p in faulty if p["alert_state"] == "alarm"]
    assert alarms, f"{ev.mode} was never detected"
    assert alarms[-1]["top_contributors"] and alarms[-1]["model_version"] == "v-test"


def test_worker_dead_letters_poison_messages_and_commits_after_flush(active, unseen_trace):
    good = [Message("M", json.dumps(e).encode()) for e in _events(unseen_trace, 0, 2 * WINDOW_SIZE)]
    poison = [Message("M", b"{not json"), Message("M", json.dumps({"machine_id": "M"}).encode())]
    source, sink = FakeSource(good[:5] + poison + good[5:]), FakeSink()
    worker = ScoringWorker(source, sink, ScoringPipeline(lambda: active), "pred", "dlq", batch_size=1000)
    assert worker.run_once() == len(good) + 2
    assert [t for t, _, _ in sink.published].count("dlq") == 2 and worker.dead_lettered == 2
    assert [t for t, _, _ in sink.published].count("pred") == 2
    assert sink.log[-1] == "flush" and source.commits == 1
    assert worker.run_once() == 0 and source.commits == 1, "empty polls must not commit"


def test_replay_is_idempotent_and_duplicates_are_dropped(active, unseen_trace):
    events = _events(unseen_trace, 0, WINDOW_SIZE)
    a, b = ScoringPipeline(lambda: active), ScoringPipeline(lambda: active)
    ida = [p["event_id"] for e in events if (p := a.process(e))]
    idb = [p["event_id"] for e in events if (p := b.process(e))]
    assert len(ida) == 1 and ida == idb, "a replayed window must produce the same event id"
    assert a.process(events[-1]) is None and a.counters["discarded"] == 1


def test_no_model_means_no_prediction_not_a_crash(unseen_trace):
    pipeline = ScoringPipeline(lambda: None)
    assert all(pipeline.process(e) is None for e in _events(unseen_trace, 0, WINDOW_SIZE))
    assert pipeline.counters["no_model"] == 1


def test_model_service_lifecycle(tmp_path, training_result, small_config, unseen_trace):
    registry = ModelRegistry(tmp_path, "machine-anomaly")
    client = TestClient(create_app(str(tmp_path)))
    assert client.get("/health/live").status_code == 200
    assert client.get("/health/ready").status_code == 503

    readings = [{"ts": e["ts"], "sensors": e["sensors"]} for e in _events(unseen_trace, 0, WINDOW_SIZE)]
    body = {"machine_id": unseen_trace.machine_id, "readings": readings}
    assert client.post("/v1/anomaly/score", json=body).status_code == 503

    card = {**build_card(training_result, small_config), "gates": {"passed": True, "checks": []}}
    version = registry.register(training_result.models[training_result.champion], card, "ci")
    assert client.get("/health/ready").status_code == 503, "a candidate is not served"
    registry.promote(version, "alice", "release")
    assert client.get("/health/ready").json()["model_version"] == version  # hot reload, no restart

    response = client.post("/v1/anomaly/score", json=body)
    assert response.status_code == 200
    payload = response.json()
    assert payload["model_version"] == version and payload["threshold"] > 0

    assert client.post("/v1/anomaly/score", json={**body, "readings": readings[:3]}).status_code == 422
    empty = [{"ts": r["ts"], "sensors": {}} for r in readings]
    assert client.post("/v1/anomaly/score", json={**body, "readings": empty}).status_code == 422
    assert client.post("/v1/anomaly/score", json={**body, "model_version": "nope"}).status_code == 404
    assert "forgeflow_model_score_requests_total 1" in client.get("/metrics").text


def test_window_never_spans_a_data_gap(active, unseen_trace):
    events = _events(unseen_trace, 0, 2 * WINDOW_SIZE)
    for event in events[WINDOW_SIZE - 5:]:
        event["ts"] += 3600        # a one-hour outage five readings before the window would close
    pipeline = ScoringPipeline(lambda: active)
    predictions = [p for e in events if (p := pipeline.process(e))]
    assert pipeline.counters["windows_reset_by_gap"] == 1
    assert len(predictions) == 1, "the 25 pre-gap readings must be dropped, not glued to later ones"
    first_after_gap = datetime.fromtimestamp(events[WINDOW_SIZE - 5]["ts"], tz=timezone.utc)
    assert predictions[0]["window_start"] == first_after_gap.strftime("%Y-%m-%dT%H:%M:%SZ")


def test_kafka_security_is_plain_locally_and_sasl_ssl_when_configured():
    assert security_config({}) == {}
    assert security_config({
        "KAFKA_SECURITY_PROTOCOL": "sasl_ssl",
        "KAFKA_SASL_USERNAME": "scorer",
        "KAFKA_SASL_PASSWORD": "s3cret",
        "KAFKA_SSL_CA_FILE": "/etc/kafka-ca/ca.crt",
    }) == {
        "security.protocol": "SASL_SSL",
        "sasl.mechanism": "SCRAM-SHA-512",
        "sasl.username": "scorer",
        "sasl.password": "s3cret",
        "ssl.ca.location": "/etc/kafka-ca/ca.crt",
    }
    with pytest.raises(ValueError):
        security_config({"KAFKA_SECURITY_PROTOCOL": "SASL_SSL"})
