package io.forgeflow.inventory.adapter.persistence;

import io.forgeflow.inventory.application.port.PartRepository;
import io.forgeflow.inventory.domain.Part;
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
class JdbcPartRepository implements PartRepository {

    private final JdbcClient jdbc;

    JdbcPartRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(Part p) {
        return jdbc.sql("""
                        insert into part (part_number, name, unit, location, on_hand, reserved, reorder_point,
                                          created_at, updated_at, updated_by)
                        values (:partNumber, :name, :unit, :location, :onHand, :reserved, :reorderPoint,
                                :createdAt, :updatedAt, :updatedBy)
                        on conflict (part_number) do nothing""")
                .param("partNumber", p.partNumber())
                .param("name", p.name())
                .param("unit", p.unit())
                .param("location", p.location())
                .param("onHand", p.onHand())
                .param("reserved", p.reserved())
                .param("reorderPoint", p.reorderPoint())
                .param("createdAt", p.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", p.updatedAt().atOffset(ZoneOffset.UTC))
                .param("updatedBy", p.updatedBy())
                .update() == 1;
    }

    @Override
    public Optional<Part> find(String partNumber) {
        return jdbc.sql("select * from part where part_number = :pn").param("pn", partNumber)
                .query(JdbcPartRepository::map).optional();
    }

    @Override
    public Optional<Part> lock(String partNumber) {
        return jdbc.sql("select * from part where part_number = :pn for update").param("pn", partNumber)
                .query(JdbcPartRepository::map).optional();
    }

    @Override
    public Part update(Part p) {
        int updated = jdbc.sql("""
                        update part
                        set name = :name, unit = :unit, location = :location, on_hand = :onHand,
                            reserved = :reserved, reorder_point = :reorderPoint, updated_at = :updatedAt,
                            updated_by = :updatedBy, version = version + 1
                        where part_number = :partNumber and version = :version""")
                .param("partNumber", p.partNumber())
                .param("version", p.version())
                .param("name", p.name())
                .param("unit", p.unit())
                .param("location", p.location())
                .param("onHand", p.onHand())
                .param("reserved", p.reserved())
                .param("reorderPoint", p.reorderPoint())
                .param("updatedAt", p.updatedAt().atOffset(ZoneOffset.UTC))
                .param("updatedBy", p.updatedBy())
                .update();
        if (updated == 0) {
            throw new ConflictException("part " + p.partNumber() + " was changed by someone else; reload it");
        }
        return new Part(p.partNumber(), p.name(), p.unit(), p.location(), p.onHand(), p.reserved(),
                p.reorderPoint(), p.createdAt(), p.updatedAt(), p.updatedBy(), p.version() + 1);
    }

    @Override
    public List<Part> search(@Nullable String query, boolean lowStockOnly, int limit) {
        String pattern = query == null ? null
                : "%" + query.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                        select * from part
                        where (cast(:pattern as text) is null
                               or lower(part_number) like :pattern or lower(name) like :pattern)
                          and (not :lowOnly or on_hand - reserved <= reorder_point)
                        order by (on_hand - reserved <= reorder_point) desc, part_number
                        limit :limit""")
                .param("pattern", pattern)
                .param("lowOnly", lowStockOnly)
                .param("limit", limit)
                .query(JdbcPartRepository::map).list();
    }

    private static Part map(ResultSet rs, int row) throws SQLException {
        return new Part(
                rs.getString("part_number"),
                rs.getString("name"),
                rs.getString("unit"),
                rs.getString("location"),
                rs.getLong("on_hand"),
                rs.getLong("reserved"),
                rs.getLong("reorder_point"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getString("updated_by"),
                rs.getLong("version"));
    }
}
