package io.forgeflow.inventory.domain;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A stocked spare part. {@code onHand} is what physically sits on the shelf; {@code reserved}
 * is the part of it promised to work orders. Immutable; every change yields a new value and
 * the repository bumps {@code version}.
 */
public record Part(
        String partNumber,
        String name,
        String unit,
        @Nullable String location,
        long onHand,
        long reserved,
        long reorderPoint,
        Instant createdAt,
        Instant updatedAt,
        String updatedBy,
        long version) {

    public Part {
        if (onHand < 0 || reserved < 0 || reorderPoint < 0) {
            throw new IllegalArgumentException("stock figures of " + partNumber + " must not be negative");
        }
        if (reserved > onHand) {
            throw new IllegalArgumentException("more of " + partNumber + " reserved than on hand");
        }
    }

    /** What a storekeeper may change about a part, apart from its stock. */
    public record Description(String name, String unit, @Nullable String location, long reorderPoint) {
    }

    public static Part create(String partNumber, Description d, long initialOnHand, String actor, Instant now) {
        if (initialOnHand < 0) {
            throw new IllegalArgumentException("initial stock must not be negative");
        }
        return new Part(partNumber, d.name(), d.unit(), d.location(), initialOnHand, 0, d.reorderPoint(),
                now, now, actor, 0);
    }

    /** Free to reserve: on the shelf and not promised to any work order. */
    @JsonProperty
    public long available() {
        return onHand - reserved;
    }

    /** Time to reorder: what is free has fallen to the reorder point or below. */
    @JsonProperty
    public boolean lowStock() {
        return available() <= reorderPoint;
    }

    public Part describedAs(Description d, String actor, Instant now) {
        return new Part(partNumber, d.name(), d.unit(), d.location(), onHand, reserved, d.reorderPoint(),
                createdAt, now, actor, version);
    }

    public Part received(long quantity, String actor, Instant now) {
        requirePositive(quantity);
        return withStock(onHand + quantity, reserved, actor, now);
    }

    /** Stocktake: the counted quantity replaces the book quantity. */
    public Part counted(long countedOnHand, String actor, Instant now) {
        if (countedOnHand < 0) {
            throw new IllegalArgumentException("counted stock must not be negative");
        }
        if (countedOnHand < reserved) {
            throw new IllegalStateException("cannot set " + partNumber + " to " + countedOnHand + " " + unit
                    + ": " + reserved + " " + unit + " are reserved for work orders; release them first");
        }
        return withStock(countedOnHand, reserved, actor, now);
    }

    public Part reserve(long quantity, String actor, Instant now) {
        requirePositive(quantity);
        if (quantity > available()) {
            throw new IllegalStateException("only " + available() + " " + unit + " of " + partNumber + " available");
        }
        return withStock(onHand, reserved + quantity, actor, now);
    }

    /** A reservation was given back: the parts stay on the shelf. */
    public Part release(long quantity, String actor, Instant now) {
        requirePositive(quantity);
        requireReserved(quantity);
        return withStock(onHand, reserved - quantity, actor, now);
    }

    /** A reservation was used up: the parts left the shelf. */
    public Part consume(long quantity, String actor, Instant now) {
        requirePositive(quantity);
        requireReserved(quantity);
        return withStock(onHand - quantity, reserved - quantity, actor, now);
    }

    private void requireReserved(long quantity) {
        if (quantity > reserved) {
            throw new IllegalStateException("only " + reserved + " " + unit + " of " + partNumber + " are reserved");
        }
    }

    private static void requirePositive(long quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
    }

    private Part withStock(long newOnHand, long newReserved, String actor, Instant now) {
        return new Part(partNumber, name, unit, location, newOnHand, newReserved, reorderPoint, createdAt, now,
                actor, version);
    }
}
