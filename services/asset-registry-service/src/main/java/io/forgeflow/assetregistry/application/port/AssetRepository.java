package io.forgeflow.assetregistry.application.port;

import io.forgeflow.assetregistry.domain.Asset;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface AssetRepository {

    /** @return false when the machine was already registered (nothing is changed then) */
    boolean insertIfAbsent(Asset asset);

    /**
     * Optimistic update.
     *
     * @throws io.forgeflow.platform.web.ConflictException when the version is stale
     */
    Asset update(Asset asset);

    Optional<Asset> find(String machineId);

    List<Asset> findAll(@Nullable String facilityId, int limit, int offset);
}
