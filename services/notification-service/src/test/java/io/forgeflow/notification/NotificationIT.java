package io.forgeflow.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.forgeflow.notification.adapter.kafka.AssetListener;
import io.forgeflow.notification.adapter.kafka.PartListener;
import io.forgeflow.notification.adapter.kafka.RecommendationListener;
import io.forgeflow.notification.adapter.kafka.WorkOrderListener;
import io.forgeflow.notification.application.DeliveryDispatcher;
import io.forgeflow.notification.application.ReminderJob;
import io.forgeflow.notification.application.port.WebhookSender;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "forgeflow.outbox.relay-enabled=false",
        // The scheduled jobs are driven by the tests, not by the timer.
        "notification.check-interval=1h",
        "notification.delivery.dispatch-interval=1h",
        "notification.delivery.max-attempts=3",
        "notification.delivery.initial-backoff=1m",
        "notification.delivery.webhooks[0].name=planning-chat",
        "notification.delivery.webhooks[0].url=https://hooks.example.invalid/planning",
        "notification.delivery.webhooks[0].roles[0]=maintenance-planner"})
class NotificationIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static final Instant START = Instant.parse("2026-03-10T08:00:00Z");

    /** A clock the tests move forward by hand. */
    static final class TestClock extends Clock {
        private volatile Instant now = START;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }
    }

    /** Records what would have been posted; fails the next {@code failures} posts. */
    static final class FakeWebhook implements WebhookSender {
        final List<String> posted = new ArrayList<>();
        final AtomicInteger failures = new AtomicInteger();

        @Override
        public synchronized void post(URI url, String text) {
            if (failures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new IllegalStateException("503 Service Unavailable from " + url.getHost());
            }
            posted.add(text);
        }
    }

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }

        @Bean
        @Primary
        FakeWebhook fakeWebhook() {
            return new FakeWebhook();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired TestClock clock;
    @Autowired FakeWebhook webhook;
    @Autowired RecommendationListener recommendations;
    @Autowired WorkOrderListener workOrders;
    @Autowired AssetListener assets;
    @Autowired PartListener parts;
    @Autowired ReminderJob reminders;
    @Autowired DeliveryDispatcher dispatcher;

    private static RequestPostProcessor user(String name, String... roles) {
        return jwt().jwt(token -> token.subject(name))
                .authorities(Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                        .toArray(GrantedAuthority[]::new));
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Field for field what machine-health-service publishes. */
    private static String recommendationEvent(String type, UUID id, String machineId, Instant createdAt) {
        return """
                {"event_id": "%s", "schema_version": 1, "event_type": "%s", "occurred_at": "%s",
                 "recommendation": {"id": "%s", "machine_id": "%s", "facility_id": "plant-7", "status": "OPEN",
                   "summary": "Inspect machine %s: persistent anomaly led by hydraulic_pressure_bar",
                   "evidence": {"prediction_event_id": "p1", "score": 8.2, "threshold": 4.1},
                   "created_at": "%s",
                   "decision": {"decided_by": null, "decided_at": null, "note": null},
                   "version": 0}}
                """.formatted(UUID.randomUUID(), type, createdAt, id, machineId, machineId, createdAt);
    }

    /** Field for field what maintenance-service publishes. */
    private static String workOrderEvent(String type, UUID id, UUID recommendationId, String machineId,
                                         String status, String priority, String assignee, LocalDate day,
                                         long version) {
        return """
                {"event_id": "%s", "schema_version": 1, "event_type": "%s", "occurred_at": "2026-03-10T08:00:00Z",
                 "work_order": {"id": "%s", "recommendation_id": "%s", "machine_id": "%s", "facility_id": "plant-7",
                   "summary": "Inspect machine %s", "priority": "%s", "priority_basis": "criticality CRITICAL",
                   "status": "%s", "approved_by": "p.planner", "assignee": %s, "scheduled_for": %s,
                   "closing_note": null, "created_at": "2026-03-10T07:00:00Z", "updated_at": "2026-03-10T08:00:00Z",
                   "updated_by": "p.planner", "version": %d}}
                """.formatted(UUID.randomUUID(), type, id, recommendationId, machineId, machineId, priority, status,
                assignee == null ? "null" : "\"" + assignee + "\"", day == null ? "null" : "\"" + day + "\"",
                version);
    }

    private JsonNode inbox(RequestPostProcessor who, String query) throws Exception {
        String body = mvc.perform(get("/api/v1/notifications" + query).with(who))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private List<JsonNode> about(JsonNode items, String machineId) {
        List<JsonNode> out = new ArrayList<>();
        items.forEach(n -> {
            if (n.path("machine_id").isString() && machineId.equals(n.path("machine_id").asString())) {
                out.add(n);
            }
        });
        return out;
    }

    private long unread(RequestPostProcessor who) throws Exception {
        String body = mvc.perform(get("/api/v1/notifications/unread-count").with(who))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).path("count").asLong();
    }

    private int countByDedupKey(String key) {
        return jdbc.sql("select count(*) from notification where dedup_key = :key").param("key", key)
                .query(Integer.class).single();
    }

    private void drainDeliveries() {
        webhook.failures.set(0);
        while (dispatcher.dispatchBatch() > 0) {
            // keep sending until nothing is due
        }
    }

    @Test
    void anonymousCallsAreRejected() throws Exception {
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/notifications/unread-count")).andExpect(status().isUnauthorized());
    }

    @Test
    void openedRecommendationReachesPlannersOnceAndOnlyPlanners() throws Exception {
        String machine = unique("M");
        UUID rec = UUID.randomUUID();
        String event = recommendationEvent("recommendation_opened", rec, machine, clock.instant());
        recommendations.onMessage(event);
        recommendations.onMessage(event); // redelivery
        assertThat(countByDedupKey("rec-opened:" + rec)).isEqualTo(1);

        List<JsonNode> planner = about(inbox(user(unique("p"), "maintenance-planner"), ""), machine);
        assertThat(planner).singleElement().satisfies(n -> {
            assertThat(n.path("kind").asString()).isEqualTo("DECISION_NEEDED");
            assertThat(n.path("severity").asString()).isEqualTo("WARNING");
            assertThat(n.path("case_id").asString()).isEqualTo(rec.toString());
            assertThat(n.path("audience").asString()).isEqualTo("maintenance-planner");
            assertThat(n.path("read").asBoolean()).isFalse();
            assertThat(n.has("created_at")).isTrue();
        });
        assertThat(about(inbox(user(unique("t"), "technician"), ""), machine)).isEmpty();
    }

    @Test
    void readStateIsPerPersonAndCounted() throws Exception {
        RequestPostProcessor anna = user(unique("anna"), "maintenance-planner");
        RequestPostProcessor ben = user(unique("ben"), "maintenance-planner");
        mvc.perform(post("/api/v1/notifications/read-all").with(anna)).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/notifications/read-all").with(ben)).andExpect(status().isNoContent());
        assertThat(unread(anna)).isZero();

        String machine = unique("M");
        recommendations.onMessage(recommendationEvent("recommendation_opened", UUID.randomUUID(), machine,
                clock.instant()));
        assertThat(unread(anna)).isEqualTo(1);
        assertThat(unread(ben)).isEqualTo(1);

        String id = about(inbox(anna, "?unread_only=true"), machine).getFirst().path("id").asString();
        mvc.perform(post("/api/v1/notifications/" + id + "/read").with(anna)).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/notifications/" + id + "/read").with(anna)).andExpect(status().isNoContent());
        assertThat(unread(anna)).isZero();
        assertThat(unread(ben)).isEqualTo(1);
        assertThat(inbox(anna, "?unread_only=true").size()).isZero();
        assertThat(about(inbox(anna, ""), machine).getFirst().path("read").asBoolean()).isTrue();

        // Not visible to a technician: as if it did not exist.
        mvc.perform(post("/api/v1/notifications/" + id + "/read").with(user(unique("t"), "technician")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/notifications/" + UUID.randomUUID() + "/read").with(anna))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/notifications?limit=0").with(anna)).andExpect(status().isBadRequest());
    }

    @Test
    void scheduledWorkReachesTheAssigneeAloneAndOverdueWorkIsChasedOnce() throws Exception {
        String machine = unique("M");
        String tech = unique("tech");
        UUID wo = UUID.randomUUID();
        UUID rec = UUID.randomUUID();
        LocalDate yesterday = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(1);

        workOrders.onMessage(workOrderEvent("work_order_opened", wo, rec, machine, "OPEN", "URGENT", null, null, 0));
        JsonNode opened = about(inbox(user(unique("p"), "maintenance-planner"), ""), machine).getFirst();
        assertThat(opened.path("kind").asString()).isEqualTo("SCHEDULE_NEEDED");
        assertThat(opened.path("severity").asString()).isEqualTo("CRITICAL");
        assertThat(opened.path("case_id").asString()).isEqualTo(rec.toString());

        workOrders.onMessage(workOrderEvent("work_order_scheduled", wo, rec, machine, "SCHEDULED", "URGENT", tech,
                yesterday, 1));
        assertThat(about(inbox(user(tech, "technician"), ""), machine)).singleElement()
                .satisfies(n -> {
                    assertThat(n.path("kind").asString()).isEqualTo("WORK_SCHEDULED");
                    assertThat(n.path("recipient").asString()).isEqualTo(tech);
                });
        assertThat(about(inbox(user(unique("other"), "technician"), ""), machine)).isEmpty();
        assertThat(about(inbox(user(unique("p"), "maintenance-planner"), ""), machine))
                .noneMatch(n -> n.path("kind").asString().equals("WORK_SCHEDULED"));

        // An older version arriving late must not undo the schedule.
        workOrders.onMessage(workOrderEvent("work_order_opened", wo, rec, machine, "OPEN", "URGENT", null, null, 0));

        reminders.check();
        reminders.check();
        assertThat(countByDedupKey("wo-overdue:" + wo + ":" + yesterday)).isEqualTo(1);
        assertThat(about(inbox(user(tech, "technician"), ""), machine))
                .extracting(n -> n.path("kind").asString()).containsExactlyInAnyOrder("WORK_SCHEDULED", "WORK_OVERDUE");

        // Started work is not overdue any more.
        UUID started = UUID.randomUUID();
        String other = unique("M");
        workOrders.onMessage(workOrderEvent("work_order_scheduled", started, rec, other, "SCHEDULED", "HIGH", tech,
                yesterday, 1));
        workOrders.onMessage(workOrderEvent("work_order_in_progress", started, rec, other, "IN_PROGRESS", "HIGH", tech,
                yesterday, 2));
        reminders.check();
        assertThat(countByDedupKey("wo-overdue:" + started + ":" + yesterday)).isZero();
    }

    @Test
    void decisionsThatWaitTooLongAreChasedOnceUnlessDecided() {
        String machine = unique("M");
        UUID waiting = UUID.randomUUID();
        UUID decided = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        Instant now = clock.instant();
        recommendations.onMessage(recommendationEvent("recommendation_opened", waiting, machine,
                now.minus(Duration.ofHours(5))));
        recommendations.onMessage(recommendationEvent("recommendation_opened", decided, machine,
                now.minus(Duration.ofHours(6))));
        recommendations.onMessage(recommendationEvent("recommendation_approved", decided, machine,
                now.minus(Duration.ofHours(6))));
        recommendations.onMessage(recommendationEvent("recommendation_opened", fresh, machine,
                now.minus(Duration.ofHours(1))));

        reminders.check();
        reminders.check();
        assertThat(countByDedupKey("rec-waiting:" + waiting)).isEqualTo(1);
        assertThat(countByDedupKey("rec-waiting:" + decided)).isZero();
        assertThat(countByDedupKey("rec-waiting:" + fresh)).isZero();

        // A late redelivery of the opening event does not bring a decided recommendation back.
        recommendations.onMessage(recommendationEvent("recommendation_opened", decided, machine,
                now.minus(Duration.ofHours(6))));
        reminders.check();
        assertThat(countByDedupKey("rec-waiting:" + decided)).isZero();
    }

    @Test
    void discoveredMachinesAndLowStockReachTheirRoles() throws Exception {
        String machine = unique("M");
        String asset = """
                {"event_id": "%s", "schema_version": 1, "event_type": "asset_discovered",
                 "occurred_at": "2026-03-10T08:00:00Z",
                 "asset": {"machine_id": "%s", "facility_id": "plant-3", "name": null, "criticality": "MEDIUM",
                   "lifecycle": "DISCOVERED", "registered_at": "2026-03-10T08:00:00Z",
                   "updated_at": "2026-03-10T08:00:00Z", "updated_by": "discovery", "version": 0}}
                """.formatted(UUID.randomUUID(), machine);
        assets.onMessage(asset);
        assets.onMessage(asset);
        assertThat(about(inbox(user(unique("a"), "asset-admin"), ""), machine)).singleElement()
                .satisfies(n -> assertThat(n.path("kind").asString()).isEqualTo("MACHINE_DISCOVERED"));

        String part = unique("SEAL");
        String eventId = UUID.randomUUID().toString();
        String lowStock = """
                {"event_id": "%s", "schema_version": 1, "event_type": "part_low_stock",
                 "occurred_at": "2026-03-10T08:00:00Z",
                 "part": {"part_number": "%s", "name": "Hydraulic seal", "unit": "pcs", "location": "A-1",
                   "on_hand": 3, "reserved": 2, "reorder_point": 4, "version": 5}}
                """.formatted(eventId, part);
        parts.onMessage(lowStock);
        parts.onMessage(lowStock);
        assertThat(countByDedupKey("low-stock:" + part + ":" + eventId + ":storekeeper")).isEqualTo(1);
        assertThat(countByDedupKey("low-stock:" + part + ":" + eventId + ":maintenance-planner")).isEqualTo(1);
        JsonNode store = inbox(user(unique("s"), "storekeeper"), "");
        List<JsonNode> mine = new ArrayList<>();
        store.forEach(n -> {
            if (n.path("body").asString().contains(part)) {
                mine.add(n);
            }
        });
        assertThat(mine).singleElement().satisfies(n -> {
            assertThat(n.path("kind").asString()).isEqualTo("LOW_STOCK");
            assertThat(n.path("body").asString()).startsWith("1 pcs of Hydraulic seal");
        });
    }

    @Test
    void malformedEventsAreRejectedForTheDeadLetterTopic() {
        assertThatThrownBy(() -> recommendations.onMessage("{not json"))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> workOrders.onMessage("{\"event_type\": \"work_order_opened\", \"work_order\": {}}"))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> parts.onMessage("{\"event_type\": \"part_low_stock\", \"part\": {\"part_number\": \"X\"}}"))
                .isInstanceOf(InvalidEventException.class);
        // Events this service does not act on are skipped, not rejected.
        recommendations.onMessage("{\"event_type\": \"recommendation_updated\", \"recommendation\": null}");
        parts.onMessage("{\"event_type\": \"part_restocked\"}");
    }

    @Test
    void webhookDeliveriesAreRetriedWithBackoffAndGivenUpAfterMaxAttempts() throws Exception {
        drainDeliveries();

        // One failure, then success after the backoff.
        String machine = unique("M");
        UUID wo = UUID.randomUUID();
        workOrders.onMessage(workOrderEvent("work_order_opened", wo, UUID.randomUUID(), machine, "OPEN", "HIGH", null,
                null, 0));
        webhook.failures.set(1);
        assertThat(dispatcher.dispatchBatch()).isEqualTo(1);
        assertThat(dispatcher.dispatchBatch()).isZero(); // not due again yet
        clock.advance(Duration.ofSeconds(61));
        assertThat(dispatcher.dispatchBatch()).isEqualTo(1);
        assertThat(webhook.posted).anyMatch(text -> text.startsWith("Schedule work on " + machine + "\n"));
        assertThat(delivery(machine)).isEqualTo("SENT/2");

        // A receiver that keeps failing: 1m, then 2m, then given up at the third attempt.
        String broken = unique("M");
        workOrders.onMessage(workOrderEvent("work_order_opened", UUID.randomUUID(), UUID.randomUUID(), broken, "OPEN",
                "HIGH", null, null, 0));
        webhook.failures.set(100);
        dispatcher.dispatchBatch();
        clock.advance(Duration.ofSeconds(61));
        dispatcher.dispatchBatch();
        clock.advance(Duration.ofSeconds(61));
        assertThat(dispatcher.dispatchBatch()).isZero(); // second backoff is 2m
        clock.advance(Duration.ofSeconds(61));
        dispatcher.dispatchBatch();
        assertThat(delivery(broken)).isEqualTo("FAILED/3");
        webhook.failures.set(0);

        mvc.perform(get("/api/v1/notifications/deliveries").with(user(unique("p"), "maintenance-planner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].channel").value("WEBHOOK"))
                .andExpect(jsonPath("$[0].target").value("planning-chat"))
                .andExpect(jsonPath("$[0].status").value("FAILED"))
                .andExpect(jsonPath("$[0].attempts").value(3))
                .andExpect(jsonPath("$[0].last_error").value("503 Service Unavailable from hooks.example.invalid"));
        mvc.perform(get("/api/v1/notifications/deliveries").with(user(unique("t"), "technician")))
                .andExpect(status().isForbidden());

        // Technicians' notifications do not go to the planners' channel.
        long before = jdbc.sql("select count(*) from delivery").query(Long.class).single();
        workOrders.onMessage(workOrderEvent("work_order_scheduled", UUID.randomUUID(), UUID.randomUUID(),
                unique("M"), "SCHEDULED", "HIGH", unique("tech"), LocalDate.parse("2026-04-01"), 1));
        assertThat(jdbc.sql("select count(*) from delivery").query(Long.class).single()).isEqualTo(before);
    }

    private String delivery(String machineId) {
        return jdbc.sql("""
                        select d.status || '/' || d.attempts from delivery d
                        join notification n on n.id = d.notification_id where n.machine_id = :machine""")
                .param("machine", machineId).query(String.class).single();
    }
}
