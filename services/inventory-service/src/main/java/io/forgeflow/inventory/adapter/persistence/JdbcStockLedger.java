package io.forgeflow.inventory.adapter.persistence;

import io.forgeflow.inventory.application.port.StockLedger;
import io.forgeflow.inventory.domain.MovementKind;
import io.forgeflow.inventory.domain.Part;
import io.forgeflow.inventory.domain.StockMovement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcStockLedger implements StockLedger {

    private final JdbcClient jdbc;

    JdbcStockLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(MovementKind kind, Part after, long quantity, @Nullable UUID workOrderId,
                       @Nullable String note, String actor, Instant at) {
        jdbc.sql("""
                        insert into stock_movement (part_number, kind, quantity, on_hand_after, reserved_after,
                                                    work_order_id, note, actor, occurred_at)
                        values (:partNumber, :kind, :quantity, :onHand, :reserved, :workOrderId, :note, :actor, :at)""")
                .param("partNumber", after.partNumber())
                .param("kind", kind.name())
                .param("quantity", quantity)
                .param("onHand", after.onHand())
                .param("reserved", after.reserved())
                .param("workOrderId", workOrderId)
                .param("note", note)
                .param("actor", actor)
                .param("at", at.atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    public List<StockMovement> recent(String partNumber, int limit) {
        return jdbc.sql("select * from stock_movement where part_number = :pn order by id desc limit :limit")
                .param("pn", partNumber)
                .param("limit", limit)
                .query((rs, row) -> new StockMovement(
                        rs.getLong("id"),
                        rs.getString("part_number"),
                        MovementKind.valueOf(rs.getString("kind")),
                        rs.getLong("quantity"),
                        rs.getLong("on_hand_after"),
                        rs.getLong("reserved_after"),
                        rs.getObject("work_order_id", UUID.class),
                        rs.getString("note"),
                        rs.getString("actor"),
                        rs.getObject("occurred_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
