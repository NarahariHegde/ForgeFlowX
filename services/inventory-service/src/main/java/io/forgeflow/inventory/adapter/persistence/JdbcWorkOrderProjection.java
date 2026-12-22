package io.forgeflow.inventory.adapter.persistence;

import io.forgeflow.inventory.application.port.WorkOrderProjection;
import io.forgeflow.inventory.domain.WorkOrderRef;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcWorkOrderProjection implements WorkOrderProjection {

    private final JdbcClient jdbc;

    JdbcWorkOrderProjection(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void upsert(WorkOrderRef w) {
        jdbc.sql("""
                        insert into work_order (id, recommendation_id, machine_id, status, updated_by, updated_at, version)
                        values (:id, :recommendationId, :machineId, :status, :updatedBy, :updatedAt, :version)
                        on conflict (id) do update
                        set recommendation_id = coalesce(excluded.recommendation_id, work_order.recommendation_id),
                            machine_id = coalesce(excluded.machine_id, work_order.machine_id),
                            status = excluded.status, updated_by = excluded.updated_by,
                            updated_at = excluded.updated_at, version = excluded.version
                        where work_order.version <= excluded.version""")
                .param("id", w.id())
                .param("recommendationId", w.recommendationId())
                .param("machineId", w.machineId())
                .param("status", w.status())
                .param("updatedBy", w.updatedBy())
                .param("updatedAt", w.updatedAt().atOffset(ZoneOffset.UTC))
                .param("version", w.version())
                .update();
    }

    @Override
    public Optional<WorkOrderRef> lock(UUID id) {
        return jdbc.sql("select * from work_order where id = :id for update").param("id", id)
                .query((rs, row) -> new WorkOrderRef(
                        rs.getObject("id", UUID.class),
                        rs.getObject("recommendation_id", UUID.class),
                        rs.getString("machine_id"),
                        rs.getString("status"),
                        rs.getString("updated_by"),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                        rs.getLong("version")))
                .optional();
    }
}
