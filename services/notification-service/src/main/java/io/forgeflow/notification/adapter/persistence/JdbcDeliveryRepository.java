package io.forgeflow.notification.adapter.persistence;

import io.forgeflow.notification.application.port.DeliveryRepository;
import io.forgeflow.notification.application.port.DeliveryView;
import io.forgeflow.notification.application.port.DueDelivery;
import io.forgeflow.notification.domain.Channel;
import io.forgeflow.notification.domain.DeliveryStatus;
import io.forgeflow.notification.domain.Severity;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcDeliveryRepository implements DeliveryRepository {

    private final JdbcClient jdbc;

    JdbcDeliveryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void add(UUID notificationId, Channel channel, String target, Instant now) {
        jdbc.sql("""
                        insert into delivery (notification_id, channel, target, status, attempts, next_attempt_at,
                                              updated_at)
                        values (:notificationId, :channel, :target, 'PENDING', 0, :now, :now)""")
                .param("notificationId", notificationId)
                .param("channel", channel.name())
                .param("target", target)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    public List<DueDelivery> claimDue(Instant now, Duration lease, int limit) {
        return jdbc.sql("""
                        update delivery d set next_attempt_at = :leaseUntil
                        from notification n
                        where n.id = d.notification_id
                          and d.id in (select id from delivery
                                       where status = 'PENDING' and next_attempt_at <= :now
                                       order by next_attempt_at limit :limit
                                       for update skip locked)
                        returning d.id, d.channel, d.target, d.attempts, n.severity, n.title, n.body""")
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("leaseUntil", now.plus(lease).atOffset(ZoneOffset.UTC))
                .param("limit", limit)
                .query((rs, row) -> new DueDelivery(rs.getLong("id"), Channel.valueOf(rs.getString("channel")),
                        rs.getString("target"), rs.getInt("attempts"), Severity.valueOf(rs.getString("severity")),
                        rs.getString("title"), rs.getString("body")))
                .list();
    }

    @Override
    public void sent(long id, int attempts, Instant now) {
        jdbc.sql("""
                        update delivery set status = 'SENT', attempts = :attempts, last_error = null, updated_at = :now
                        where id = :id""")
                .param("id", id).param("attempts", attempts).param("now", now.atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public void retryAt(long id, int attempts, Instant nextAttempt, String error, Instant now) {
        jdbc.sql("""
                        update delivery set attempts = :attempts, next_attempt_at = :next, last_error = :error,
                                            updated_at = :now
                        where id = :id""")
                .param("id", id).param("attempts", attempts).param("next", nextAttempt.atOffset(ZoneOffset.UTC))
                .param("error", error).param("now", now.atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public void failed(long id, int attempts, String error, Instant now) {
        jdbc.sql("""
                        update delivery set status = 'FAILED', attempts = :attempts, last_error = :error,
                                            updated_at = :now
                        where id = :id""")
                .param("id", id).param("attempts", attempts).param("error", error)
                .param("now", now.atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public List<DeliveryView> recent(int limit) {
        return jdbc.sql("""
                        select d.notification_id, n.title, d.channel, d.target, d.status, d.attempts, d.last_error,
                               d.updated_at
                        from delivery d join notification n on n.id = d.notification_id
                        order by d.updated_at desc, d.id desc limit :limit""")
                .param("limit", limit)
                .query((rs, row) -> new DeliveryView(rs.getObject("notification_id", UUID.class),
                        rs.getString("title"), Channel.valueOf(rs.getString("channel")), rs.getString("target"),
                        DeliveryStatus.valueOf(rs.getString("status")), rs.getInt("attempts"),
                        rs.getString("last_error"), rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
