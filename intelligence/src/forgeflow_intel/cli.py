"""Command line entry point: train, promote, rollback, serve, score-stream, simulate."""
from __future__ import annotations

import argparse
import json
import logging
import os
import signal
import sys
import time

from .anomaly.training import MODEL_NAME, TrainingConfig, format_report, train_and_register
from .registry.registry import ModelRegistry, RegistryError

TELEMETRY_TOPIC = "forgeflow.telemetry.machine-readings.v1"
PREDICTIONS_TOPIC = "forgeflow.predictions.machine-anomaly.v1"
TELEMETRY_DLQ_TOPIC = "forgeflow.telemetry.machine-readings.dlq.v1"


def _registry(args) -> ModelRegistry:
    return ModelRegistry(args.registry, MODEL_NAME)


def cmd_train(args) -> int:
    version, result = train_and_register(_registry(args), TrainingConfig(), actor=args.actor)
    print(format_report(result))
    print(f"registered candidate version: {version} (not deployed; use 'promote')")
    return 0


def cmd_promote(args) -> int:
    registry = _registry(args)
    version = args.version or (registry.versions() or [None])[-1]
    if version is None:
        raise RegistryError("no registered versions")
    registry.promote(version, args.approver, args.reason)
    print(f"production -> {version} (approved by {args.approver})")
    return 0


def cmd_rollback(args) -> int:
    print(f"production -> {_registry(args).rollback(args.approver, args.reason)} (rollback by {args.approver})")
    return 0


def cmd_status(args) -> int:
    registry = _registry(args)
    print(json.dumps({"production": registry.production_version(), "versions": registry.versions(),
                      "history": registry.history()}, indent=2))
    return 0


def cmd_serve(args) -> int:
    import uvicorn
    from .serving.app import create_app
    uvicorn.run(create_app(args.registry), host="0.0.0.0", port=args.port, log_level="info")
    return 0


def cmd_score_stream(args) -> int:
    from .serving.provider import ModelProvider
    from .streaming.kafka_io import KafkaSink, KafkaSource
    from .streaming.pipeline import ScoringPipeline
    from .streaming.ports import ScoringWorker

    provider = ModelProvider(_registry(args))
    pipeline = ScoringPipeline(provider.active)
    source = KafkaSource(args.bootstrap, "forgeflow-anomaly-scorer", TELEMETRY_TOPIC)
    worker = ScoringWorker(source, KafkaSink(args.bootstrap, "anomaly-scorer"), pipeline,
                           PREDICTIONS_TOPIC, TELEMETRY_DLQ_TOPIC)
    stop = {"flag": False}
    signal.signal(signal.SIGTERM, lambda *_: stop.update(flag=True))
    last_log = time.monotonic()
    try:
        while not stop["flag"]:
            worker.run_once()
            if time.monotonic() - last_log > 15:
                logging.info("scorer %s dlq=%d quality=%s", pipeline.counters, worker.dead_lettered,
                             dict(pipeline.quality.issue_counts))
                last_log = time.monotonic()
    except KeyboardInterrupt:
        pass
    finally:
        source.close()
    return 0


def cmd_simulate(args) -> int:
    """Replay an unseen simulated fleet into Kafka (different seed than training)."""
    from .streaming.kafka_io import KafkaSink
    from .telemetry.schema import TelemetryReading
    from .telemetry.simulator import SimulationConfig, simulate_fleet

    # A fresh id prefix per run: these are machines the trained model has never seen, and a
    # second run must not look like late data from the first one.
    fleet = args.fleet or time.strftime("L%d%H%M", time.gmtime())
    cfg = SimulationConfig(n_machines=args.machines, days=args.days, seed=args.seed, machine_prefix=fleet,
                           mean_days_between_faults=args.mean_days_between_faults)
    traces = simulate_fleet(cfg)
    for trace in traces:
        for ev in trace.events:
            logging.info("scheduled fault %s on %s: steps %d-%d", ev.mode, ev.machine_id, ev.start_step, ev.end_step)
    sink = KafkaSink(args.bootstrap, "telemetry-simulator")
    steps = len(traces[0].ts)
    interval = len(traces) / args.rate
    sent = 0
    for k in range(steps):
        tick = time.monotonic()
        for trace in traces:
            reading = TelemetryReading(trace.machine_id, trace.facility_id, k, int(trace.ts[k]),
                                       tuple(float(v) for v in trace.values[k]))
            sink.publish(TELEMETRY_TOPIC, trace.machine_id, json.dumps(reading.to_event()).encode())
            sent += 1
        if k % 500 == 0:
            sink.flush()
            logging.info("published %d readings (simulated step %d/%d)", sent, k, steps)
        time.sleep(max(0.0, interval - (time.monotonic() - tick)))
    sink.flush()
    logging.info("simulation finished: %d readings", sent)
    return 0


def main(argv: list[str] | None = None) -> int:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    parser = argparse.ArgumentParser(prog="forgeflow-intel")
    parser.add_argument("--registry", default=os.environ.get("MODEL_REGISTRY_DIR", "/models"))
    parser.add_argument("--bootstrap", default=os.environ.get("KAFKA_BOOTSTRAP_SERVERS", "kafka:9092"))
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("train"); p.add_argument("--actor", default="training-pipeline"); p.set_defaults(fn=cmd_train)
    for name, fn in (("promote", cmd_promote), ("rollback", cmd_rollback)):
        p = sub.add_parser(name)
        p.add_argument("--approver", required=True)
        p.add_argument("--reason", required=True)
        if name == "promote":
            p.add_argument("--version", help="defaults to the most recently registered version")
        p.set_defaults(fn=fn)
    sub.add_parser("status").set_defaults(fn=cmd_status)
    p = sub.add_parser("serve"); p.add_argument("--port", type=int, default=8000); p.set_defaults(fn=cmd_serve)
    sub.add_parser("score-stream").set_defaults(fn=cmd_score_stream)
    p = sub.add_parser("simulate")
    p.add_argument("--machines", type=int, default=6)
    p.add_argument("--days", type=int, default=10)
    p.add_argument("--seed", type=int, default=2026)
    p.add_argument("--rate", type=float, default=1500.0, help="readings per second")
    p.add_argument("--mean-days-between-faults", type=float, default=5.0)
    p.add_argument("--fleet", help="machine id prefix; defaults to a new one per run")
    p.set_defaults(fn=cmd_simulate)

    args = parser.parse_args(argv)
    try:
        return args.fn(args)
    except RegistryError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
