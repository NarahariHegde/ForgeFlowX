package io.forgeflow.maintenance.domain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * How much work is where: the numbers behind the overview, counted over all work orders
 * rather than over one page of a list.
 *
 * @param byStatus         every status, also those with no work orders (0)
 * @param activeByPriority open, scheduled and in-progress work orders by priority
 * @param overdue          scheduled for a day that has passed and not started
 */
public record WorkOrderSummary(Map<WorkOrderStatus, Long> byStatus, Map<Priority, Long> activeByPriority,
                               long overdue) {

    public WorkOrderSummary {
        byStatus = complete(WorkOrderStatus.class, byStatus);
        activeByPriority = complete(Priority.class, activeByPriority);
    }

    /** Fills in the missing keys with 0 and keeps the declaration order, so clients need no defaults. */
    private static <E extends Enum<E>> Map<E, Long> complete(Class<E> type, Map<E, Long> counts) {
        EnumMap<E, Long> all = new EnumMap<>(type);
        for (E key : type.getEnumConstants()) {
            all.put(key, counts.getOrDefault(key, 0L));
        }
        return Collections.unmodifiableMap(all);
    }
}
