package io.forgeflow.maintenance.adapter.persistence;

import io.forgeflow.maintenance.application.port.WorkOrderRepository;
import io.forgeflow.maintenance.domain.Priority;
import io.forgeflow.maintenance.domain.WorkOrder;
import io.forgeflow.maintenance.domain.WorkOrderStatus;
import io.forgeflow.maintenance.domain.WorkOrderSummary;
import io.forgeflow.platform.web.ConflictException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcWorkOrderRepository implements WorkOrderRepository {

    private final JdbcClient jdbc;

    JdbcWorkOrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(WorkOrder w) {
        return jdbc.sql("""
                        insert into work_order (id, recommendation_id, machine_id, facility_id, summary, priority,
                                                priority_basis, status, approved_by, created_at, updated_at, updated_by)
                        values (:id, :recommendationId, :machineId, :facilityId, :summary, :priority,
                                :priorityBasis, :status, :approvedBy, :createdAt, :updatedAt, :updatedBy)
                        on conflict (recommendation_id) do nothing""")
                .param("id", w.id())
                .param("recommendationId", w.recommendationId())
                .param("machineId", w.machineId())
                .param("facilityId", w.facilityId())
                .param("summary", w.summary())
                .param("priority", w.priority().name())
                .param("priorityBasis", w.priorityBasis())
                .param("status", w.status().name())
                .param("approvedBy", w.approvedBy())
                .param("createdAt", w.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", w.updatedAt().atOffset(ZoneOffset.UTC))
                .param("updatedBy", w.updatedBy())
                .update() == 1;
    }

    @Override
    public WorkOrder update(WorkOrder w) {
        int updated = jdbc.sql("""
                        update work_order
                        set status = :status, assignee = :assignee, scheduled_for = :scheduledFor,
                            closing_note = :closingNote, updated_at = :updatedAt, updated_by = :updatedBy,
                            version = version + 1
                        where id = :id and version = :version""")
                .param("id", w.id())
                .param("version", w.version())
                .param("status", w.status().name())
                .param("assignee", w.assignee())
                .param("scheduledFor", w.scheduledFor())
                .param("closingNote", w.closingNote())
                .param("updatedAt", w.updatedAt().atOffset(ZoneOffset.UTC))
                .param("updatedBy", w.updatedBy())
                .update();
        if (updated == 0) {
            throw new ConflictException("work order " + w.id() + " was changed by someone else; reload it");
        }
        return new WorkOrder(w.id(), w.recommendationId(), w.machineId(), w.facilityId(), w.summary(), w.priority(),
                w.priorityBasis(), w.status(), w.approvedBy(), w.assignee(), w.scheduledFor(), w.closingNote(),
                w.createdAt(), w.updatedAt(), w.updatedBy(), w.version() + 1);
    }

    @Override
    public Optional<WorkOrder> find(UUID id) {
        return jdbc.sql("select * from work_order where id = :id").param("id", id)
                .query(JdbcWorkOrderRepository::map).optional();
    }

    @Override
    public List<WorkOrder> findAll(Filter filter, Order order, int limit, int offset) {
        // Only the criteria that are set become conditions; every value is a bind parameter.
        List<String> conditions = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        if (!filter.statuses().isEmpty()) {
            conditions.add("status in (:statuses)");
            params.put("statuses", filter.statuses().stream().map(Enum::name).sorted().toList());
        }
        if (filter.machineId() != null) {
            conditions.add("machine_id = :machineId");
            params.put("machineId", filter.machineId());
        }
        if (filter.recommendationId() != null) {
            conditions.add("recommendation_id = :recommendationId");
            params.put("recommendationId", filter.recommendationId());
        }
        String where = conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions);
        String orderBy = switch (order) {
            case PRIORITY -> "array_position(array['URGENT', 'HIGH', 'NORMAL', 'LOW'], priority), created_at, id";
            case RECENT -> "updated_at desc, id";
        };
        return jdbc.sql("select * from work_order" + where + " order by " + orderBy + " limit :limit offset :offset")
                .params(params)
                .param("limit", limit)
                .param("offset", offset)
                .query(JdbcWorkOrderRepository::map).list();
    }

    @Override
    public WorkOrderSummary summarize(LocalDate today) {
        record Group(WorkOrderStatus status, Priority priority, long total, long overdue) {
        }
        List<Group> groups = jdbc.sql("""
                        select status, priority, count(*) as total,
                               count(*) filter (where status = 'SCHEDULED' and scheduled_for < :today) as overdue
                        from work_order
                        group by status, priority""")
                .param("today", today)
                .query((rs, row) -> new Group(WorkOrderStatus.valueOf(rs.getString("status")),
                        Priority.valueOf(rs.getString("priority")), rs.getLong("total"), rs.getLong("overdue")))
                .list();
        Map<WorkOrderStatus, Long> byStatus = new EnumMap<>(WorkOrderStatus.class);
        Map<Priority, Long> activeByPriority = new EnumMap<>(Priority.class);
        for (Group g : groups) {
            byStatus.merge(g.status(), g.total(), Long::sum);
            if (!g.status().isClosed()) {
                activeByPriority.merge(g.priority(), g.total(), Long::sum);
            }
        }
        return new WorkOrderSummary(byStatus, activeByPriority, groups.stream().mapToLong(Group::overdue).sum());
    }

    private static WorkOrder map(ResultSet rs, int row) throws SQLException {
        return new WorkOrder(
                rs.getObject("id", UUID.class),
                rs.getObject("recommendation_id", UUID.class),
                rs.getString("machine_id"),
                rs.getString("facility_id"),
                rs.getString("summary"),
                Priority.valueOf(rs.getString("priority")),
                rs.getString("priority_basis"),
                WorkOrderStatus.valueOf(rs.getString("status")),
                rs.getString("approved_by"),
                rs.getString("assignee"),
                rs.getObject("scheduled_for", LocalDate.class),
                rs.getString("closing_note"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getString("updated_by"),
                rs.getLong("version"));
    }
}
