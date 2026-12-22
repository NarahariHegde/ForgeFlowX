package io.forgeflow.reliability.adapter.persistence;

import io.forgeflow.reliability.application.port.CaseFacts;
import io.forgeflow.reliability.domain.CaseFact;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcCaseFacts implements CaseFacts {

    private final JdbcClient jdbc;

    JdbcCaseFacts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void lock(UUID recommendationId) {
        // A transaction-scoped advisory lock also covers a case that has no row yet.
        jdbc.sql("select 1 from pg_advisory_xact_lock(hashtextextended(:id, 0))")
                .param("id", recommendationId.toString())
                .query(Integer.class).single();
    }

    @Override
    public Optional<CaseFact> find(UUID recommendationId) {
        return jdbc.sql("select * from case_fact where recommendation_id = :id")
                .param("id", recommendationId)
                .query(JdbcCaseFacts::map).optional();
    }

    @Override
    public void save(CaseFact f) {
        jdbc.sql("""
                        insert into case_fact (recommendation_id, machine_id, facility_id, alarm_at, decided_at,
                                               decision, decided_by, work_order_id, priority, assignee,
                                               scheduled_for, first_scheduled_at, started_at, completed_at,
                                               cancelled_at, status, status_at, updated_at)
                        values (:recommendationId, :machineId, :facilityId, :alarmAt, :decidedAt,
                                :decision, :decidedBy, :workOrderId, :priority, :assignee,
                                :scheduledFor, :firstScheduledAt, :startedAt, :completedAt,
                                :cancelledAt, :status, :statusAt, :updatedAt)
                        on conflict (recommendation_id) do update set
                            machine_id = excluded.machine_id, facility_id = excluded.facility_id,
                            alarm_at = excluded.alarm_at, decided_at = excluded.decided_at,
                            decision = excluded.decision, decided_by = excluded.decided_by,
                            work_order_id = excluded.work_order_id, priority = excluded.priority,
                            assignee = excluded.assignee, scheduled_for = excluded.scheduled_for,
                            first_scheduled_at = excluded.first_scheduled_at, started_at = excluded.started_at,
                            completed_at = excluded.completed_at, cancelled_at = excluded.cancelled_at,
                            status = excluded.status, status_at = excluded.status_at,
                            updated_at = excluded.updated_at""")
                .param("recommendationId", f.recommendationId())
                .param("machineId", f.machineId())
                .param("facilityId", f.facilityId())
                .param("alarmAt", Rows.param(f.alarmAt()))
                .param("decidedAt", Rows.param(f.decidedAt()))
                .param("decision", f.decision())
                .param("decidedBy", f.decidedBy())
                .param("workOrderId", f.workOrderId())
                .param("priority", f.priority())
                .param("assignee", f.assignee())
                .param("scheduledFor", f.scheduledFor())
                .param("firstScheduledAt", Rows.param(f.firstScheduledAt()))
                .param("startedAt", Rows.param(f.startedAt()))
                .param("completedAt", Rows.param(f.completedAt()))
                .param("cancelledAt", Rows.param(f.cancelledAt()))
                .param("status", f.status())
                .param("statusAt", Rows.param(f.statusAt()))
                .param("updatedAt", Rows.param(f.updatedAt()))
                .update();
    }

    private static CaseFact map(ResultSet rs, int row) throws SQLException {
        return new CaseFact(
                rs.getObject("recommendation_id", UUID.class),
                rs.getString("machine_id"),
                rs.getString("facility_id"),
                Rows.instant(rs, "alarm_at"),
                Rows.instant(rs, "decided_at"),
                rs.getString("decision"),
                rs.getString("decided_by"),
                Rows.uuid(rs, "work_order_id"),
                rs.getString("priority"),
                rs.getString("assignee"),
                Rows.date(rs, "scheduled_for"),
                Rows.instant(rs, "first_scheduled_at"),
                Rows.instant(rs, "started_at"),
                Rows.instant(rs, "completed_at"),
                Rows.instant(rs, "cancelled_at"),
                rs.getString("status"),
                Rows.requiredInstant(rs, "status_at"),
                Rows.requiredInstant(rs, "updated_at"));
    }
}
