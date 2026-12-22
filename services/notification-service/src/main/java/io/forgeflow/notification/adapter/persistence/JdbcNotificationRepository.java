package io.forgeflow.notification.adapter.persistence;

import io.forgeflow.notification.application.port.InboxItem;
import io.forgeflow.notification.application.port.NotificationRepository;
import io.forgeflow.notification.application.port.Reader;
import io.forgeflow.notification.domain.Notification;
import io.forgeflow.notification.domain.NotificationKind;
import io.forgeflow.notification.domain.Severity;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcNotificationRepository implements NotificationRepository {

    /** A notification for one person is theirs alone; one for a role is for everyone holding it. */
    private static final String VISIBLE = """
            ((n.recipient is null and n.audience in (:roles)) or n.recipient = :username)""";
    private static final String UNREAD = """
            not exists (select 1 from notification_read r where r.notification_id = n.id and r.username = :username)""";

    private final JdbcClient jdbc;

    JdbcNotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(Notification n) {
        return jdbc.sql("""
                        insert into notification (id, kind, severity, title, body, machine_id, case_id, audience,
                                                  recipient, dedup_key, created_at)
                        values (:id, :kind, :severity, :title, :body, :machineId, :caseId, :audience,
                                :recipient, :dedupKey, :createdAt)
                        on conflict (dedup_key) do nothing""")
                .param("id", n.id())
                .param("kind", n.kind().name())
                .param("severity", n.severity().name())
                .param("title", n.title())
                .param("body", n.body())
                .param("machineId", n.machineId())
                .param("caseId", n.caseId())
                .param("audience", n.audience())
                .param("recipient", n.recipient())
                .param("dedupKey", n.dedupKey())
                .param("createdAt", n.createdAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    @Override
    public List<InboxItem> inbox(Reader reader, boolean unreadOnly, int limit) {
        return jdbc.sql("""
                        select n.id, n.kind, n.severity, n.title, n.body, n.machine_id, n.case_id, n.audience,
                               n.recipient, n.created_at, not (%s) as read
                        from notification n
                        where %s %s
                        order by n.created_at desc, n.id
                        limit :limit""".formatted(UNREAD, VISIBLE, unreadOnly ? "and " + UNREAD : ""))
                .param("roles", roles(reader))
                .param("username", reader.username())
                .param("limit", limit)
                .query(JdbcNotificationRepository::item)
                .list();
    }

    @Override
    public long unreadCount(Reader reader) {
        return jdbc.sql("select count(*) from notification n where " + VISIBLE + " and " + UNREAD)
                .param("roles", roles(reader))
                .param("username", reader.username())
                .query(Long.class).single();
    }

    @Override
    public boolean markRead(UUID id, Reader reader, Instant now) {
        boolean visible = jdbc.sql("select count(*) from notification n where n.id = :id and " + VISIBLE)
                .param("id", id)
                .param("roles", roles(reader))
                .param("username", reader.username())
                .query(Long.class).single() > 0;
        if (visible) {
            jdbc.sql("""
                            insert into notification_read (notification_id, username, read_at)
                            values (:id, :username, :now) on conflict do nothing""")
                    .param("id", id)
                    .param("username", reader.username())
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .update();
        }
        return visible;
    }

    @Override
    public void markAllRead(Reader reader, Instant now) {
        jdbc.sql("""
                        insert into notification_read (notification_id, username, read_at)
                        select n.id, :username, :now from notification n where %s and %s
                        on conflict do nothing""".formatted(VISIBLE, UNREAD))
                .param("roles", roles(reader))
                .param("username", reader.username())
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    public int purgeCreatedBefore(Instant cutoff) {
        return jdbc.sql("delete from notification where created_at < :cutoff")
                .param("cutoff", cutoff.atOffset(ZoneOffset.UTC)).update();
    }

    /** Never empty, so the IN list is valid SQL; the blank entry matches no audience. */
    private static List<String> roles(Reader reader) {
        List<String> roles = new ArrayList<>(reader.roles());
        roles.add("");
        return roles;
    }

    private static InboxItem item(ResultSet rs, int row) throws SQLException {
        return new InboxItem(rs.getObject("id", UUID.class),
                NotificationKind.valueOf(rs.getString("kind")),
                Severity.valueOf(rs.getString("severity")),
                rs.getString("title"),
                rs.getString("body"),
                rs.getString("machine_id"),
                rs.getObject("case_id", UUID.class),
                rs.getString("audience"),
                rs.getString("recipient"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getBoolean("read"));
    }
}
