"""Model service: synchronous anomaly scoring over HTTP.

Callers send raw readings; features are computed here with the same code used in
training, so no caller can introduce training-serving skew. The service is
stateless (models come from the registry volume) and therefore replicable.
"""
from __future__ import annotations

import os
import time
from collections import Counter

import numpy as np
from fastapi import FastAPI, HTTPException
from fastapi.responses import PlainTextResponse
from pydantic import BaseModel, Field

from ..anomaly.training import MODEL_NAME
from ..features.windows import (FEATURE_SET_VERSION, MIN_VALID_FRACTION, WINDOW_SIZE,
                                compute_window_features, valid_fraction)
from ..registry.registry import ModelRegistry, RegistryError
from ..telemetry.schema import SENSORS, apply_range_limits
from .provider import ModelProvider

MAX_READINGS = 240  # bounded request size keeps latency predictable


class Reading(BaseModel):
    ts: int
    sensors: dict[str, float | None]


class ScoreRequest(BaseModel):
    machine_id: str = Field(min_length=1, max_length=64)
    readings: list[Reading] = Field(min_length=WINDOW_SIZE, max_length=MAX_READINGS)
    model_version: str | None = None  # explicit version routing (shadow / canary comparisons)


class ScoreResponse(BaseModel):
    machine_id: str
    score: float
    threshold: float
    is_anomalous: bool
    model_name: str
    model_version: str
    feature_set_version: str
    top_contributors: list[dict]
    data_quality: dict
    baseline: str  # "machine" = judged against its own baseline, "fleet" = fleet-wide spread


def create_app(registry_root: str | None = None, model_name: str = MODEL_NAME) -> FastAPI:
    registry = ModelRegistry(registry_root or os.environ.get("MODEL_REGISTRY_DIR", "/models"), model_name)
    provider = ModelProvider(registry)
    metrics: Counter[str] = Counter()
    app = FastAPI(title="ForgeFlow model service", version="1")

    @app.get("/health/live")
    def live() -> dict:
        return {"status": "up"}

    @app.get("/health/ready")
    def ready() -> dict:
        loaded = provider.production()
        if loaded is None:
            raise HTTPException(503, "no production model")
        return {"status": "ready", "model_name": loaded.name, "model_version": loaded.version}

    @app.get("/v1/models")
    def models() -> dict:
        return {"model_name": model_name, "production": registry.production_version(),
                "versions": registry.versions(), "history": registry.history()[-20:]}

    @app.post("/v1/anomaly/score", response_model=ScoreResponse)
    def score(request: ScoreRequest) -> ScoreResponse:
        started = time.perf_counter()
        try:
            loaded = provider.version(request.model_version) if request.model_version else provider.production()
        except RegistryError as exc:
            raise HTTPException(404, str(exc)) from exc
        if loaded is None:
            metrics["score_no_model_total"] += 1
            raise HTTPException(503, "no production model")

        latest = sorted(request.readings, key=lambda r: r.ts)[-WINDOW_SIZE:]
        window = apply_range_limits(np.array(
            [[np.nan if r.sensors.get(s) is None else r.sensors[s] for s in SENSORS] for r in latest],
            dtype=float))
        quality = float(valid_fraction(window))
        if quality < MIN_VALID_FRACTION:
            metrics["score_insufficient_data_total"] += 1
            raise HTTPException(422, f"insufficient valid sensor data ({quality:.0%})")

        features = compute_window_features(window, latest[-1].ts)
        machine = [request.machine_id]
        value = float(loaded.model.score(features, machine)[0])
        anomalous = value > loaded.model.threshold
        metrics["score_requests_total"] += 1
        metrics["score_anomalous_total"] += int(anomalous)
        metrics["score_seconds_sum_micros"] += int((time.perf_counter() - started) * 1e6)
        return ScoreResponse(
            machine_id=request.machine_id, score=value, threshold=loaded.model.threshold,
            is_anomalous=anomalous, model_name=loaded.name, model_version=loaded.version,
            feature_set_version=FEATURE_SET_VERSION,
            top_contributors=loaded.model.explain(features, machine) if anomalous else [],
            data_quality={"valid_fraction": round(quality, 4)},
            baseline="machine" if loaded.model.has_baseline(request.machine_id) else "fleet")

    @app.get("/metrics", response_class=PlainTextResponse)
    def prometheus() -> str:
        return "".join(f"forgeflow_model_{k} {v}\n" for k, v in sorted(metrics.items()))

    return app
