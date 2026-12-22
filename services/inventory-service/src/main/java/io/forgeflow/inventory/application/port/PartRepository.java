package io.forgeflow.inventory.application.port;

import io.forgeflow.inventory.domain.Part;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface PartRepository {

    /** @return false if a part with that number already exists */
    boolean insertIfAbsent(Part part);

    Optional<Part> find(String partNumber);

    /** Reads the part and locks its row until the transaction ends, so stock changes are serialized. */
    Optional<Part> lock(String partNumber);

    /** Stores the part if it is still at {@code part.version()}; returns it at the next version. */
    Part update(Part part);

    /** Low-stock parts first, then by part number. */
    List<Part> search(@Nullable String query, boolean lowStockOnly, int limit);
}
