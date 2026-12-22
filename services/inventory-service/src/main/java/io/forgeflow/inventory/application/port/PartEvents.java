package io.forgeflow.inventory.application.port;

import io.forgeflow.inventory.domain.Part;

/** Publishes changes of parts on forgeflow.inventory.parts.v1 (in the caller's transaction). */
public interface PartEvents {

    String CREATED = "part_created";
    String UPDATED = "part_updated";
    String STOCK_CHANGED = "stock_changed";
    String LOW_STOCK = "part_low_stock";
    String RESTOCKED = "part_restocked";

    void publish(String eventType, Part part);
}
