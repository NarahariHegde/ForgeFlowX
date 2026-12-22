package io.forgeflow.maintenance.adapter.assetregistry;

import java.util.Optional;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/** The remote call with its retry policy. Kept separate so the retry proxy is actually applied. */
@Component
class AssetRegistryGateway {

    private final AssetRegistryApi api;

    AssetRegistryGateway(AssetRegistryApi api) {
        this.api = api;
    }

    /** Retries what may succeed a moment later (I/O errors, 5xx); a 4xx is final. */
    @Retryable(includes = {ResourceAccessException.class, HttpServerErrorException.class},
            maxRetries = 2, delay = 200, multiplier = 2)
    Optional<String> criticalityOf(String machineId) {
        try {
            return Optional.ofNullable(api.get(machineId).criticality());
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }
}
