package io.forgeflow.machinehealth.adapter.persistence;

import io.forgeflow.machinehealth.application.port.RecommendationRepository;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation.Decision;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation.Evidence;
import io.forgeflow.machinehealth.domain.RecommendationStatus;
import io.forgeflow.machinehealth.domain.RecommendationSummary;
import io.forgeflow.platform.web.ConflictException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcRecommendationRepository implements RecommendationRepository {

    private static final String COLUMNS = """
            id, machine_id, facility_id, status, summary, evidence::text as evidence, created_at,
            decided_by, decided_at, decision_note, version""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcRecommendationRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void insert(MaintenanceRecommendation r) {
        jdbc.sql("""
                        insert into recommendation (id, machine_id, facility_id, status, summary, evidence, created_at)
                        values (:id, :machineId, :facilityId, :status, :summary, cast(:evidence as jsonb), :createdAt)""")
                .param("id", r.id())
                .param("machineId", r.machineId())
                .param("facilityId", r.facilityId())
                .param("status", r.status().name())
                .param("summary", r.summary())
                .param("evidence", json.writeValueAsString(r.evidence()))
                .param("createdAt", r.createdAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    public MaintenanceRecommendation update(MaintenanceRecommendation r) {
        Decision decision = r.decision();
        int updated = jdbc.sql("""
                        update recommendation
                        set status = :status, summary = :summary, evidence = cast(:evidence as jsonb),
                            decided_by = :decidedBy, decided_at = :decidedAt, decision_note = :note,
                            version = version + 1
                        where id = :id and version = :version""")
                .param("id", r.id())
                .param("version", r.version())
                .param("status", r.status().name())
                .param("summary", r.summary())
                .param("evidence", json.writeValueAsString(r.evidence()))
                .param("decidedBy", decision == null ? null : decision.decidedBy())
                .param("decidedAt", decision == null ? null : decision.decidedAt().atOffset(ZoneOffset.UTC))
                .param("note", decision == null ? null : decision.note())
                .update();
        if (updated == 0) {
            throw new ConflictException("recommendation " + r.id() + " was changed by someone else; reload it");
        }
        return new MaintenanceRecommendation(r.id(), r.machineId(), r.facilityId(), r.status(), r.summary(),
                r.evidence(), r.createdAt(), decision, r.version() + 1);
    }

    @Override
    public Optional<MaintenanceRecommendation> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from recommendation where id = :id")
                .param("id", id).query(this::map).optional();
    }

    @Override
    public Optional<MaintenanceRecommendation> findPendingFor(String machineId) {
        return jdbc.sql("select " + COLUMNS + " from recommendation"
                        + " where machine_id = :machineId and status = 'PENDING_APPROVAL'")
                .param("machineId", machineId).query(this::map).optional();
    }

    @Override
    public List<MaintenanceRecommendation> findAll(@Nullable RecommendationStatus status, @Nullable String machineId,
                                                   int limit, int offset) {
        return jdbc.sql("select " + COLUMNS + " from recommendation"
                        + " where (cast(:status as text) is null or status = :status)"
                        + " and (cast(:machineId as text) is null or machine_id = :machineId)"
                        + " order by created_at desc, id limit :limit offset :offset")
                .param("status", status == null ? null : status.name())
                .param("machineId", machineId)
                .param("limit", limit)
                .param("offset", offset)
                .query(this::map).list();
    }

    @Override
    public RecommendationSummary summarize() {
        record Group(RecommendationStatus status, long total, Instant oldest) {
        }
        List<Group> groups = jdbc.sql(
                        "select status, count(*) as total, min(created_at) as oldest from recommendation group by status")
                .query((rs, row) -> new Group(RecommendationStatus.valueOf(rs.getString("status")),
                        rs.getLong("total"), rs.getObject("oldest", OffsetDateTime.class).toInstant()))
                .list();
        Map<RecommendationStatus, Long> byStatus = new EnumMap<>(RecommendationStatus.class);
        groups.forEach(g -> byStatus.put(g.status(), g.total()));
        Instant oldestPending = groups.stream().filter(g -> g.status() == RecommendationStatus.PENDING_APPROVAL)
                .map(Group::oldest).findFirst().orElse(null);
        return new RecommendationSummary(byStatus, oldestPending);
    }

    private MaintenanceRecommendation map(ResultSet rs, int row) throws SQLException {
        String decidedBy = rs.getString("decided_by");
        Decision decision = decidedBy == null ? null : new Decision(decidedBy,
                rs.getObject("decided_at", OffsetDateTime.class).toInstant(), rs.getString("decision_note"));
        return new MaintenanceRecommendation(
                rs.getObject("id", UUID.class),
                rs.getString("machine_id"),
                rs.getString("facility_id"),
                RecommendationStatus.valueOf(rs.getString("status")),
                rs.getString("summary"),
                json.readValue(rs.getString("evidence"), Evidence.class),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                decision,
                rs.getLong("version"));
    }
}
