"""File-backed model registry with stage transitions, approval gates and rollback.

Repository pattern over a shared artifact volume:

    <root>/<model_name>/registry.json                 stage pointers + audit history
    <root>/<model_name>/versions/<version>/model.joblib
    <root>/<model_name>/versions/<version>/card.json  model card: target, data, metrics, lineage

Training only ever *registers* a candidate. Becoming the production model is a
separate, attributed act (``promote``) that is refused unless the candidate's
recorded evaluation gates passed. Serving depends only on these files, never on
a tracking server, so registry tooling outages cannot take inference down.
"""
from __future__ import annotations

import hashlib
import json
import os
import tempfile
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import joblib


class RegistryError(RuntimeError):
    pass


def _now() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _atomic_write_json(path: Path, payload: dict[str, Any]) -> None:
    fd, tmp = tempfile.mkstemp(dir=path.parent, suffix=".tmp")
    with os.fdopen(fd, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, indent=2, sort_keys=True, allow_nan=False)  # strict JSON for any reader
    os.replace(tmp, path)  # readers see the old or the new file, never a partial one


@dataclass(frozen=True, slots=True)
class LoadedModel:
    name: str
    version: str
    model: Any
    card: dict[str, Any]


class ModelRegistry:
    def __init__(self, root: str | os.PathLike[str], model_name: str) -> None:
        self.model_name = model_name
        self._dir = Path(root) / model_name
        self._state_path = self._dir / "registry.json"

    # -- state ---------------------------------------------------------------
    def _state(self) -> dict[str, Any]:
        if not self._state_path.exists():
            return {"production": None, "previous": [], "history": []}
        return json.loads(self._state_path.read_text(encoding="utf-8"))

    def _record(self, state: dict[str, Any], action: str, version: str, actor: str, reason: str) -> None:
        state["history"].append(
            {"action": action, "version": version, "actor": actor, "reason": reason, "at": _now()}
        )
        self._dir.mkdir(parents=True, exist_ok=True)
        _atomic_write_json(self._state_path, state)

    def state_token(self) -> float:
        """Cheap change marker so servers can hot-reload after promote/rollback."""
        return self._state_path.stat().st_mtime if self._state_path.exists() else 0.0

    # -- write side ----------------------------------------------------------
    def register(self, model: Any, card: dict[str, Any], actor: str) -> str:
        version = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ") + "-" + card["lineage"]["dataset_fingerprint"][:6]
        base, n = version, 1
        while (self._dir / "versions" / version).exists():  # same-second registrations
            n += 1
            version = f"{base}-{n}"
        vdir = self._dir / "versions" / version
        vdir.mkdir(parents=True)
        joblib.dump(model, vdir / "model.joblib")
        card = {**card, "model_name": self.model_name, "version": version, "registered_at": _now(),
                "artifact_sha256": _sha256(vdir / "model.joblib")}
        _atomic_write_json(vdir / "card.json", card)
        self._record(self._state(), "register", version, actor, "trained candidate")
        return version

    def promote(self, version: str, approver: str, reason: str) -> None:
        if not approver.strip():
            raise RegistryError("promotion requires an approver identity")
        card = self.card(version)
        gates = card.get("gates", {})
        if not gates.get("passed", False):
            failed = [c["name"] for c in gates.get("checks", []) if not c["passed"]]
            raise RegistryError(f"version {version} failed evaluation gates: {failed or 'no gate results'}")
        state = self._state()
        if state["production"] == version:
            raise RegistryError(f"version {version} is already in production")
        if state["production"]:
            state["previous"].append(state["production"])
        state["production"] = version
        self._record(state, "promote", version, approver, reason)

    def rollback(self, approver: str, reason: str) -> str:
        if not approver.strip():
            raise RegistryError("rollback requires an approver identity")
        state = self._state()
        if not state["previous"]:
            raise RegistryError("no previous production version to roll back to")
        state["production"] = state["previous"].pop()
        self._record(state, "rollback", state["production"], approver, reason)
        return state["production"]

    # -- read side -----------------------------------------------------------
    def production_version(self) -> str | None:
        return self._state()["production"]

    def versions(self) -> list[str]:
        vdir = self._dir / "versions"
        return sorted(p.name for p in vdir.iterdir()) if vdir.exists() else []

    def history(self) -> list[dict[str, Any]]:
        return self._state()["history"]

    def card(self, version: str) -> dict[str, Any]:
        path = self._dir / "versions" / version / "card.json"
        if not path.exists():
            raise RegistryError(f"unknown version {version}")
        return json.loads(path.read_text(encoding="utf-8"))

    def load(self, version: str | None = None) -> LoadedModel:
        version = version or self.production_version()
        if version is None:
            raise RegistryError(f"no production version of {self.model_name}")
        card = self.card(version)
        artifact = self._dir / "versions" / version / "model.joblib"
        if _sha256(artifact) != card["artifact_sha256"]:
            raise RegistryError(f"artifact checksum mismatch for {version}")
        return LoadedModel(self.model_name, version, joblib.load(artifact), card)
