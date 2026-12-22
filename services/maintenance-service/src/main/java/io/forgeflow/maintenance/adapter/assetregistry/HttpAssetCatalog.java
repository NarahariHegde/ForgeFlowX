package io.forgeflow.maintenance.adapter.assetregistry;

import io.forgeflow.maintenance.application.port.AssetCatalog;
import io.forgeflow.maintenance.domain.Criticality;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Anti-corruption layer and graceful degradation: translates the registry's answer into
 * this service's own terms, and turns every failure into "unknown" so that master data
 * being unavailable never blocks a work order.
 */
@Component
public class HttpAssetCatalog implements AssetCatalog {

    private static final Logger log = LoggerFactory.getLogger(HttpAssetCatalog.class);

    private final AssetRegistryGateway gateway;
    private final Counter failures;

    HttpAssetCatalog(AssetRegistryGateway gateway, MeterRegistry metrics) {
        this.gateway = gateway;
        this.failures = metrics.counter("maintenance.asset_registry.lookup_failures");
    }

    @Override
    public Optional<Criticality> criticalityOf(String machineId) {
        try {
            return gateway.criticalityOf(machineId).flatMap(HttpAssetCatalog::parse);
        } catch (RuntimeException e) {
            failures.increment();
            log.warn("asset registry lookup for {} failed, using default priority: {}", machineId, e.toString());
            return Optional.empty();
        }
    }

    private static Optional<Criticality> parse(String value) {
        try {
            return Optional.of(Criticality.valueOf(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty(); // a level this service does not know yet
        }
    }
}
