package io.forgeflow.maintenance.adapter.persistence;

import io.forgeflow.maintenance.application.port.WorkOrderHistory;
import io.forgeflow.maintenance.domain.WorkOrderActivity;
import io.forgeflow.maintenance.domain.WorkOrderStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcWorkOrderHistory implements WorkOrderHistory {

    private final JdbcClient jdbc;

    JdbcWorkOrderHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(WorkOrderActivity a) {
        jdbc.sql("""
                        insert into work_order_activity (work_order_id, sequence, kind, status, actor, occurred_at,
                                                         assignee, scheduled_for, note)
                        values (:workOrderId, :sequence, :kind, :status, :actor, :occurredAt,
                                :assignee, :scheduledFor, :note)""")
                .param("workOrderId", a.workOrderId())
                .param("sequence", a.sequence())
                .param("kind", a.kind().name())
                .param("status", a.status().name())
                .param("actor", a.actor())
                .param("occurredAt", a.occurredAt().atOffset(ZoneOffset.UTC))
                .param("assignee", a.assignee())
                .param("scheduledFor", a.scheduledFor())
                .param("note", a.note())
                .update();
    }

    @Override
    public List<WorkOrderActivity> of(UUID workOrderId) {
        return jdbc.sql("select * from work_order_activity where work_order_id = :id order by sequence")
                .param("id", workOrderId)
                .query(JdbcWorkOrderHistory::map).list();
    }

    private static WorkOrderActivity map(ResultSet rs, int row) throws SQLException {
        return new WorkOrderActivity(
                rs.getObject("work_order_id", UUID.class),
                rs.getLong("sequence"),
                WorkOrderActivity.Kind.valueOf(rs.getString("kind")),
                WorkOrderStatus.valueOf(rs.getString("status")),
                rs.getString("actor"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getString("assignee"),
                rs.getObject("scheduled_for", LocalDate.class),
                rs.getString("note"));
    }
}
