"""Hot-reloading access to registry models for the model service and the scorer."""
from __future__ import annotations

import logging
import threading

from ..registry.registry import LoadedModel, ModelRegistry, RegistryError
from ..streaming.pipeline import ActiveModel

log = logging.getLogger(__name__)


class ModelProvider:
    """Caches loaded versions and follows the registry's production pointer.

    A promote or rollback changes ``registry.json``; the next call notices the new
    state token and switches version without a restart. If the new version cannot
    be loaded the provider keeps serving the last good one.
    """

    def __init__(self, registry: ModelRegistry) -> None:
        self._registry = registry
        self._lock = threading.Lock()
        self._cache: dict[str, LoadedModel] = {}
        self._token: float | None = None
        self._production: LoadedModel | None = None

    def production(self) -> LoadedModel | None:
        token = self._registry.state_token()
        with self._lock:
            if token != self._token:
                try:
                    version = self._registry.production_version()
                    self._production = self._load(version) if version else None
                    self._token = token
                except (RegistryError, OSError, ValueError) as exc:
                    log.error("keeping previous model; failed to load production: %s", exc)
            return self._production

    def version(self, version: str) -> LoadedModel:
        with self._lock:
            return self._load(version)

    def _load(self, version: str) -> LoadedModel:
        if version not in self._cache:
            self._cache[version] = self._registry.load(version)
            log.info("loaded %s version %s", self._registry.model_name, version)
        return self._cache[version]

    def active(self) -> ActiveModel | None:
        loaded = self.production()
        return ActiveModel(loaded.name, loaded.version, loaded.model) if loaded else None
