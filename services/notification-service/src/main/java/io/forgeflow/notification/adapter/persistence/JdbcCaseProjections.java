package io.forgeflow.notification.adapter.persistence;

import io.forgeflow.notification.application.port.CaseProjections;
import io.forgeflow.notification.domain.PendingDecision;
import io.forgeflow.notification.domain.ScheduledWork;
import io.forgeflow.notification.domain.WorkOrderFact;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcCaseProjections implements CaseProjections {

    private final JdbcClient jdbc;

    JdbcCaseProjections(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void recommendationOpened(UUID id, String machineId, @Nullable String facilityId, Instant createdAt) {
        jdbc.sql("""
                        insert into pending_recommendation (id, machine_id, facility_id, created_at)
                        values (:id, :machineId, :facilityId, :createdAt) on conflict (id) do nothing""")
                .param("id", id).param("machineId", machineId).param("facilityId", facilityId)
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public void recommendationDecided(UUID id, String machineId, @Nullable String facilityId, Instant createdAt) {
        jdbc.sql("""
                        insert into pending_recommendation (id, machine_id, facility_id, created_at, decided)
                        values (:id, :machineId, :facilityId, :createdAt, true)
                        on conflict (id) do update set decided = true""")
                .param("id", id).param("machineId", machineId).param("facilityId", facilityId)
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public void workOrderChanged(WorkOrderFact w) {
        jdbc.sql("""
                        insert into scheduled_work (work_order_id, recommendation_id, machine_id, assignee,
                                                    scheduled_for, status, version)
                        values (:id, :recommendationId, :machineId, :assignee, :scheduledFor, :status, :version)
                        on conflict (work_order_id) do update
                        set recommendation_id = excluded.recommendation_id, machine_id = excluded.machine_id,
                            assignee = excluded.assignee, scheduled_for = excluded.scheduled_for,
                            status = excluded.status, version = excluded.version
                        where excluded.version >= scheduled_work.version""")
                .param("id", w.id()).param("recommendationId", w.recommendationId())
                .param("machineId", w.machineId()).param("assignee", w.assignee())
                .param("scheduledFor", w.scheduledFor()).param("status", w.status())
                .param("version", w.version()).update();
    }

    @Override
    public List<PendingDecision> undecidedAndNotRemindedSince(Instant cutoff) {
        return jdbc.sql("""
                        select id, machine_id, created_at from pending_recommendation
                        where not decided and not reminded and created_at <= :cutoff
                        order by created_at limit 500""")
                .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                .query((rs, row) -> new PendingDecision(rs.getObject("id", UUID.class), rs.getString("machine_id"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    @Override
    public void reminded(UUID recommendationId) {
        jdbc.sql("update pending_recommendation set reminded = true where id = :id")
                .param("id", recommendationId).update();
    }

    @Override
    public List<ScheduledWork> scheduledBeforeAndNotFlagged(LocalDate day) {
        return jdbc.sql("""
                        select work_order_id, recommendation_id, machine_id, assignee, scheduled_for
                        from scheduled_work
                        where status = 'SCHEDULED' and scheduled_for < :day
                          and overdue_notified_for is distinct from scheduled_for
                        order by scheduled_for limit 500""")
                .param("day", day)
                .query((rs, row) -> new ScheduledWork(rs.getObject("work_order_id", UUID.class),
                        rs.getObject("recommendation_id", UUID.class), rs.getString("machine_id"),
                        rs.getString("assignee"), rs.getObject("scheduled_for", LocalDate.class)))
                .list();
    }

    @Override
    public void flaggedOverdue(UUID workOrderId, LocalDate scheduledFor) {
        jdbc.sql("update scheduled_work set overdue_notified_for = :day where work_order_id = :id")
                .param("id", workOrderId).param("day", scheduledFor).update();
    }
}
