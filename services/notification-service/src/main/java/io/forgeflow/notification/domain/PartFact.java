package io.forgeflow.notification.domain;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * What this service needs of a spare-part stock event.
 *
 * @param occurrence identifies this crossing of the reorder point (the event id, or failing that its time)
 */
public record PartFact(String eventType, String partNumber, String name, @Nullable String unit,
                       BigDecimal available, @Nullable BigDecimal reorderPoint, String occurrence) {

    public static final String LOW_STOCK = "part_low_stock";
}
