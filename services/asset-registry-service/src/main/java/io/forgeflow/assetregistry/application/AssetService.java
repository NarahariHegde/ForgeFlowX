package io.forgeflow.assetregistry.application;

import io.forgeflow.assetregistry.application.port.AssetEvents;
import io.forgeflow.assetregistry.application.port.AssetRepository;
import io.forgeflow.assetregistry.domain.Asset;
import io.forgeflow.platform.web.ConflictException;
import io.forgeflow.platform.web.NotFoundException;
import java.time.Clock;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssetService {

    private static final Logger log = LoggerFactory.getLogger(AssetService.class);

    private final AssetRepository repository;
    private final AssetEvents events;
    private final Clock clock;

    public AssetService(AssetRepository repository, AssetEvents events, Clock clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
    }

    /** Idempotent: registering a known machine again is a no-op. */
    @Transactional
    public boolean discover(String machineId, String facilityId) {
        Asset asset = Asset.discovered(machineId, facilityId, clock.instant());
        boolean created = repository.insertIfAbsent(asset);
        if (created) {
            log.info("discovered machine {} in facility {}", machineId, facilityId);
            events.publish(AssetEvents.DISCOVERED, asset);
        }
        return created;
    }

    /** @param expectedVersion the version the caller last read; a stale one is refused */
    @Transactional
    public Asset describe(String machineId, Asset.Description description, long expectedVersion, String actor) {
        Asset current = get(machineId);
        if (current.version() != expectedVersion) {
            throw new ConflictException("asset " + machineId + " is at version " + current.version()
                    + ", not " + expectedVersion + "; reload it");
        }
        Asset updated = repository.update(current.describedAs(description, actor, clock.instant()));
        events.publish(AssetEvents.UPDATED, updated);
        return updated;
    }

    @Transactional(readOnly = true)
    public Asset get(String machineId) {
        return repository.find(machineId)
                .orElseThrow(() -> new NotFoundException("no asset with machine id " + machineId));
    }

    @Transactional(readOnly = true)
    public List<Asset> list(@Nullable String facilityId, int limit, int offset) {
        return repository.findAll(facilityId, limit, offset);
    }
}
