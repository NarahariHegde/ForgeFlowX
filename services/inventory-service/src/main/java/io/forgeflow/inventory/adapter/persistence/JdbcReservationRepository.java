package io.forgeflow.inventory.adapter.persistence;

import io.forgeflow.inventory.application.port.ReservationRepository;
import io.forgeflow.inventory.domain.Reservation;
import io.forgeflow.inventory.domain.ReservationLine;
import io.forgeflow.inventory.domain.ReservationStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcReservationRepository implements ReservationRepository {

    private final JdbcClient jdbc;

    JdbcReservationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Reservation r) {
        jdbc.sql("""
                        insert into reservation (id, work_order_id, part_number, quantity, status, reserved_by,
                                                 reserved_at)
                        values (:id, :workOrderId, :partNumber, :quantity, :status, :reservedBy, :reservedAt)""")
                .param("id", r.id())
                .param("workOrderId", r.workOrderId())
                .param("partNumber", r.partNumber())
                .param("quantity", r.quantity())
                .param("status", r.status().name())
                .param("reservedBy", r.reservedBy())
                .param("reservedAt", r.reservedAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    public Optional<Reservation> lock(UUID id) {
        return jdbc.sql("select * from reservation where id = :id for update").param("id", id)
                .query(JdbcReservationRepository::map).optional();
    }

    @Override
    public List<Reservation> lockOpen(UUID workOrderId) {
        return jdbc.sql("""
                        select * from reservation where work_order_id = :wo and status = 'RESERVED'
                        order by part_number, id for update""")
                .param("wo", workOrderId)
                .query(JdbcReservationRepository::map).list();
    }

    @Override
    public void close(Reservation r) {
        Instant closedAt = r.closedAt();
        jdbc.sql("update reservation set status = :status, closed_at = :closedAt, closed_by = :closedBy where id = :id")
                .param("id", r.id())
                .param("status", r.status().name())
                .param("closedAt", closedAt == null ? null : closedAt.atOffset(ZoneOffset.UTC))
                .param("closedBy", r.closedBy())
                .update();
    }

    @Override
    public List<ReservationLine> findByWorkOrder(UUID workOrderId) {
        return jdbc.sql("""
                        select r.*, p.name as part_name, p.unit
                        from reservation r join part p on p.part_number = r.part_number
                        where r.work_order_id = :wo
                        order by r.reserved_at, r.id""")
                .param("wo", workOrderId)
                .query((rs, row) -> new ReservationLine(
                        rs.getObject("id", UUID.class),
                        rs.getObject("work_order_id", UUID.class),
                        rs.getString("part_number"),
                        rs.getString("part_name"),
                        rs.getString("unit"),
                        rs.getLong("quantity"),
                        ReservationStatus.valueOf(rs.getString("status")),
                        rs.getString("reserved_by"),
                        rs.getObject("reserved_at", OffsetDateTime.class).toInstant(),
                        instant(rs, "closed_at"),
                        rs.getString("closed_by")))
                .list();
    }

    private static Reservation map(ResultSet rs, int row) throws SQLException {
        return new Reservation(
                rs.getObject("id", UUID.class),
                rs.getObject("work_order_id", UUID.class),
                rs.getString("part_number"),
                rs.getLong("quantity"),
                ReservationStatus.valueOf(rs.getString("status")),
                rs.getString("reserved_by"),
                rs.getObject("reserved_at", OffsetDateTime.class).toInstant(),
                instant(rs, "closed_at"),
                rs.getString("closed_by"));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
