package io.forgeflow.reliability.adapter.persistence;

import io.forgeflow.reliability.application.port.ProcessedEvents;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcProcessedEvents implements ProcessedEvents {

    private final JdbcClient jdbc;

    JdbcProcessedEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean markProcessed(UUID eventId, Instant now) {
        return jdbc.sql("""
                        insert into processed_event (event_id, processed_at) values (:id, :now)
                        on conflict (event_id) do nothing""")
                .param("id", eventId)
                .param("now", Rows.param(now))
                .update() == 1;
    }

    @Override
    public int purgeProcessedBefore(Instant cutoff) {
        return jdbc.sql("delete from processed_event where processed_at < :cutoff")
                .param("cutoff", Rows.param(cutoff))
                .update();
    }
}
