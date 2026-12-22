package io.forgeflow.maintenance.application;

import io.forgeflow.maintenance.application.port.AssetCatalog;
import io.forgeflow.maintenance.application.port.WorkOrderEvents;
import io.forgeflow.maintenance.application.port.WorkOrderHistory;
import io.forgeflow.maintenance.application.port.WorkOrderRepository;
import io.forgeflow.maintenance.domain.PriorityPolicy;
import io.forgeflow.maintenance.domain.WorkOrder;
import io.forgeflow.maintenance.domain.WorkOrderActivity;
import io.forgeflow.maintenance.domain.WorkOrderCommand;
import io.forgeflow.maintenance.domain.WorkOrderSummary;
import io.forgeflow.platform.web.NotFoundException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class WorkOrderService {

    private static final Logger log = LoggerFactory.getLogger(WorkOrderService.class);

    private final WorkOrderRepository repository;
    private final WorkOrderHistory history;
    private final WorkOrderEvents events;
    private final AssetCatalog assets;
    private final PriorityPolicy priorityPolicy;
    private final TransactionOperations transactions;
    private final Clock clock;

    public WorkOrderService(WorkOrderRepository repository, WorkOrderHistory history, WorkOrderEvents events,
                            AssetCatalog assets, PriorityPolicy priorityPolicy, TransactionOperations transactions,
                            Clock clock) {
        this.repository = repository;
        this.history = history;
        this.events = events;
        this.assets = assets;
        this.priorityPolicy = priorityPolicy;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * Idempotent: a redelivered approval does not create a second work order.
     * The remote lookup happens before the transaction, so no database connection
     * is held while waiting for another service.
     */
    public Optional<WorkOrder> openFor(ApprovedRecommendation approved) {
        PriorityPolicy.Assessment priority = priorityPolicy.assess(assets.criticalityOf(approved.machineId()));
        WorkOrder workOrder = WorkOrder.open(UUID.randomUUID(), approved.recommendationId(), approved.machineId(),
                approved.facilityId(), approved.summary(), approved.approvedBy(), priority, clock.instant());
        Boolean created = transactions.execute(status -> {
            if (!repository.insertIfAbsent(workOrder)) {
                return false;
            }
            history.append(WorkOrderActivity.opened(workOrder));
            events.publish("work_order_opened", workOrder);
            return true;
        });
        if (!Boolean.TRUE.equals(created)) {
            return Optional.empty();
        }
        log.info("opened work order {} for machine {} with priority {} ({})", workOrder.id(),
                workOrder.machineId(), workOrder.priority(), workOrder.priorityBasis());
        return Optional.of(workOrder);
    }

    /**
     * Applies a command to the work order's state machine and records who did it:
     * the new state, the step in the history and the event commit together.
     */
    public WorkOrder execute(UUID id, WorkOrderCommand command, String actor) {
        WorkOrder changed = transactions.execute(status -> {
            WorkOrder current = get(id);
            WorkOrder next = repository.update(current.apply(command, actor, clock.instant()));
            history.append(WorkOrderActivity.of(current, command, next));
            events.publish("work_order_" + next.status().name().toLowerCase(Locale.ROOT), next);
            return next;
        });
        if (changed == null) {
            throw new IllegalStateException("transaction returned no work order");
        }
        log.info("work order {} is now {} (by {})", id, changed.status(), actor);
        return changed;
    }

    public WorkOrder get(UUID id) {
        return repository.find(id).orElseThrow(() -> new NotFoundException("no work order with id " + id));
    }

    /** Every step of one work order, oldest first. */
    public List<WorkOrderActivity> history(UUID id) {
        get(id); // an unknown id is a 404, not an empty history
        return history.of(id);
    }

    public List<WorkOrder> list(WorkOrderRepository.Filter filter, WorkOrderRepository.Order order, int limit,
                                int offset) {
        return repository.findAll(filter, order, limit, offset);
    }

    public WorkOrderSummary summary() {
        // The same notion of "today" as the state machine uses for "not in the past".
        return repository.summarize(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC));
    }
}
