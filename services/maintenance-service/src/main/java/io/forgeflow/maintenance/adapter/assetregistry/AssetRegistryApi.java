package io.forgeflow.maintenance.adapter.assetregistry;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/** Declarative HTTP client for the asset registry; only the field this service uses is mapped. */
@HttpExchange("/api/v1/assets")
interface AssetRegistryApi {

    record AssetView(@Nullable String criticality) {
    }

    @GetExchange("/{machineId}")
    AssetView get(@PathVariable String machineId);
}
