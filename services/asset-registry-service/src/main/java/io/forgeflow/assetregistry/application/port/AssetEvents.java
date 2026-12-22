package io.forgeflow.assetregistry.application.port;

import io.forgeflow.assetregistry.domain.Asset;

/** Outbound port, called inside the transaction that changed the asset. */
public interface AssetEvents {

    String DISCOVERED = "asset_discovered";
    String UPDATED = "asset_updated";

    void publish(String eventType, Asset asset);
}
