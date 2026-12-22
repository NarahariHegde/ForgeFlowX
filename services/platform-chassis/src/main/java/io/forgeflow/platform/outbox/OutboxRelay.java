package io.forgeflow.platform.outbox;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polling publisher for the outbox table.
 *
 * A transaction-scoped advisory lock makes one instance at a time the relay, which keeps
 * the per-key order of events. Rows are marked published only after the broker has
 * acknowledged the whole batch; a failure rolls the batch back and it is sent again, so
 * consumers must be idempotent.
 */
public final class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long RELAY_LOCK = 0x466F726765466C77L; // "ForgeFlw"

    private record Row(long id, String topic, String msgKey, String payload) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final KafkaOperations<String, String> kafka;
    private final OutboxProperties properties;
    private final Counter published;

    public OutboxRelay(JdbcClient jdbc, TransactionTemplate transactions, KafkaOperations<String, String> kafka,
                       OutboxProperties properties, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.kafka = kafka;
        this.properties = properties;
        this.published = metrics.counter("forgeflow.outbox.published");
        Gauge.builder("forgeflow.outbox.pending", this, OutboxRelay::pending)
                .description("events committed but not yet delivered to Kafka").register(metrics);
    }

    @Scheduled(fixedDelayString = "${forgeflow.outbox.poll-interval:500ms}")
    public void relay() {
        try {
            Integer sent;
            do {
                sent = transactions.execute(status -> publishBatch());
            } while (sent != null && sent == properties.batchSize());
        } catch (RuntimeException e) {
            log.warn("outbox relay will retry: {}", e.toString());
        }
    }

    @Scheduled(fixedDelayString = "${forgeflow.outbox.cleanup-interval:1h}")
    public void purgeDelivered() {
        int removed = jdbc.sql("delete from outbox where published_at < :cutoff")
                .param("cutoff", Timestamp.from(Instant.now().minus(properties.retention()))).update();
        if (removed > 0) {
            log.info("purged {} delivered outbox events", removed);
        }
    }

    private int publishBatch() {
        boolean leader = jdbc.sql("select pg_try_advisory_xact_lock(:lock)").param("lock", RELAY_LOCK)
                .query(Boolean.class).single();
        if (!leader) {
            return 0;
        }
        List<Row> rows = jdbc.sql("""
                        select id, topic, msg_key, payload::text as payload from outbox
                        where published_at is null order by id limit :limit""")
                .param("limit", properties.batchSize()).query(Row.class).list();
        if (rows.isEmpty()) {
            return 0;
        }
        List<CompletableFuture<?>> acks = new ArrayList<>(rows.size());
        for (Row row : rows) {
            acks.add(kafka.send(row.topic(), row.msgKey(), row.payload()));
        }
        try {
            CompletableFuture.allOf(acks.toArray(CompletableFuture[]::new))
                    .get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while publishing outbox events", e);
        } catch (Exception e) {
            throw new IllegalStateException("broker did not acknowledge outbox events", e);
        }
        jdbc.sql("update outbox set published_at = now() where id in (:ids)")
                .param("ids", rows.stream().map(Row::id).toList()).update();
        published.increment(rows.size());
        return rows.size();
    }

    private double pending() {
        try {
            return jdbc.sql("select count(*) from outbox where published_at is null").query(Long.class).single();
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }
}
