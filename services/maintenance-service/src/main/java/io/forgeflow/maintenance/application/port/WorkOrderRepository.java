package io.forgeflow.maintenance.application.port;

import io.forgeflow.maintenance.domain.WorkOrder;
import io.forgeflow.maintenance.domain.WorkOrderStatus;
import io.forgeflow.maintenance.domain.WorkOrderSummary;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface WorkOrderRepository {

    /** Which work orders to list. Every criterion that is empty or null matches everything. */
    record Filter(Set<WorkOrderStatus> statuses, @Nullable String machineId, @Nullable UUID recommendationId) {

        public static final Filter ALL = new Filter(Set.of(), null, null);

        public Filter {
            statuses = Set.copyOf(statuses);
        }
    }

    enum Order {
        /** Most urgent first, then oldest first: the order work should be picked up in. */
        PRIORITY,
        /** Most recently changed first: what just happened. */
        RECENT
    }

    /** @return false when a work order for the same recommendation already exists (nothing is changed then) */
    boolean insertIfAbsent(WorkOrder workOrder);

    /**
     * Optimistic update.
     *
     * @throws io.forgeflow.platform.web.ConflictException when the version is stale
     */
    WorkOrder update(WorkOrder workOrder);

    Optional<WorkOrder> find(UUID id);

    List<WorkOrder> findAll(Filter filter, Order order, int limit, int offset);

    /** @param today the day before which a scheduled, unstarted work order counts as overdue */
    WorkOrderSummary summarize(LocalDate today);
}
