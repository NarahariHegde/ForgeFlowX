package io.forgeflow.assetregistry.adapter.persistence;

import io.forgeflow.assetregistry.application.port.AssetRepository;
import io.forgeflow.assetregistry.domain.Asset;
import io.forgeflow.assetregistry.domain.Criticality;
import io.forgeflow.assetregistry.domain.Lifecycle;
import io.forgeflow.platform.web.ConflictException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcAssetRepository implements AssetRepository {

    private final JdbcClient jdbc;

    JdbcAssetRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(Asset a) {
        return jdbc.sql("""
                        insert into asset (machine_id, facility_id, name, criticality, lifecycle,
                                           registered_at, updated_at, updated_by)
                        values (:machineId, :facilityId, :name, :criticality, :lifecycle,
                                :registeredAt, :updatedAt, :updatedBy)
                        on conflict (machine_id) do nothing""")
                .param("machineId", a.machineId())
                .param("facilityId", a.facilityId())
                .param("name", a.name())
                .param("criticality", a.criticality().name())
                .param("lifecycle", a.lifecycle().name())
                .param("registeredAt", a.registeredAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", a.updatedAt().atOffset(ZoneOffset.UTC))
                .param("updatedBy", a.updatedBy())
                .update() == 1;
    }

    @Override
    public Asset update(Asset a) {
        int updated = jdbc.sql("""
                        update asset
                        set facility_id = :facilityId, name = :name, criticality = :criticality,
                            lifecycle = :lifecycle, updated_at = :updatedAt, updated_by = :updatedBy,
                            version = version + 1
                        where machine_id = :machineId and version = :version""")
                .param("machineId", a.machineId())
                .param("version", a.version())
                .param("facilityId", a.facilityId())
                .param("name", a.name())
                .param("criticality", a.criticality().name())
                .param("lifecycle", a.lifecycle().name())
                .param("updatedAt", a.updatedAt().atOffset(ZoneOffset.UTC))
                .param("updatedBy", a.updatedBy())
                .update();
        if (updated == 0) {
            throw new ConflictException("asset " + a.machineId() + " was changed by someone else; reload it");
        }
        return new Asset(a.machineId(), a.facilityId(), a.name(), a.criticality(), a.lifecycle(),
                a.registeredAt(), a.updatedAt(), a.updatedBy(), a.version() + 1);
    }

    @Override
    public Optional<Asset> find(String machineId) {
        return jdbc.sql("select * from asset where machine_id = :id").param("id", machineId)
                .query(JdbcAssetRepository::map).optional();
    }

    @Override
    public List<Asset> findAll(@Nullable String facilityId, int limit, int offset) {
        return jdbc.sql("""
                        select * from asset
                        where (cast(:facilityId as text) is null or facility_id = :facilityId)
                        order by machine_id limit :limit offset :offset""")
                .param("facilityId", facilityId)
                .param("limit", limit)
                .param("offset", offset)
                .query(JdbcAssetRepository::map).list();
    }

    private static Asset map(ResultSet rs, int row) throws SQLException {
        return new Asset(
                rs.getString("machine_id"),
                rs.getString("facility_id"),
                rs.getString("name"),
                Criticality.valueOf(rs.getString("criticality")),
                Lifecycle.valueOf(rs.getString("lifecycle")),
                rs.getObject("registered_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getString("updated_by"),
                rs.getLong("version"));
    }
}
