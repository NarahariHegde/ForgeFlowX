package io.forgeflow.reliability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.forgeflow.platform.kafka.InvalidEventException;
import io.forgeflow.reliability.adapter.kafka.RecommendationListener;
import io.forgeflow.reliability.adapter.kafka.WorkOrderListener;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Replays a week of maintenance on three machines (today is 2026-03-20, UTC) and checks
 * every KPI against numbers worked out by hand:
 * <pre>
 * A  M-1  alarm 15th 08:00, approved +2h, scheduled for 16th (t.anna), started 16th 08:00, done 12:00
 *         (work order events delivered before the recommendation; "completed" delivered twice)
 * B  M-1  alarm 17th 00:00, rejected +6h
 * C  M-2  alarm 18th 00:00, approved +4h, scheduled for 19th (t.ben), never started: overdue
 * D  M-2  alarm 18th 12:00, approved +8h, work order cancelled on the 19th
 * E  M-3  alarm 19th 00:00, approved +1h, scheduled for 19th (t.ben), started late on the 20th, done +3h
 * F  M-3  alarm 20th 08:00, awaiting decision
 * G  M-1  alarm 1st (before the period), approved, in progress with t.anna since the 2nd
 * </pre>
 */
@Testcontainers
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "forgeflow.outbox.relay-enabled=false"})
class ReliabilityIT {

    static final Instant NOW = Instant.parse("2026-03-20T12:00:00Z");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired RecommendationListener recommendations;
    @Autowired WorkOrderListener workOrders;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;

    private static RequestPostProcessor viewer() {
        return jwt().jwt(token -> token.subject("v.viewer")).authorities(new GrantedAuthority[0]);
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    private static String t(String dayAndTime) {
        return "2026-03-" + dayAndTime + ":00Z";
    }

    private String rec(String eventId, String type, String occurred, String caseName, String machine,
                       String facility, String status, String created, String decidedBy, String decidedAt) {
        Map<String, Object> decision = null;
        if (decidedBy != null) {
            decision = new LinkedHashMap<>();
            decision.put("decided_by", decidedBy);
            decision.put("decided_at", t(decidedAt));
            decision.put("note", null);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", id(caseName));
        r.put("machine_id", machine);
        r.put("facility_id", facility);
        r.put("status", status);
        r.put("summary", "Inspect " + machine);
        r.put("evidence", Map.of("score", 0.97));
        r.put("created_at", t(created));
        r.put("decision", decision);
        r.put("version", 0);
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("event_id", id(eventId));
        e.put("schema_version", 1);
        e.put("event_type", type);
        e.put("occurred_at", t(occurred));
        e.put("recommendation", r);
        return json.writeValueAsString(e);
    }

    private String wo(String eventId, String type, String occurred, String caseName, String machine,
                      String facility, String status, String assignee, String scheduledFor) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("id", id("wo-" + caseName));
        w.put("recommendation_id", id(caseName));
        w.put("machine_id", machine);
        w.put("facility_id", facility);
        w.put("summary", "Inspect " + machine);
        w.put("priority", "HIGH");
        w.put("priority_basis", "criticality HIGH");
        w.put("status", status);
        w.put("approved_by", "p.planner");
        w.put("assignee", assignee);
        w.put("scheduled_for", scheduledFor == null ? null : "2026-03-" + scheduledFor);
        w.put("closing_note", null);
        w.put("created_at", t(occurred));
        w.put("updated_at", t(occurred));
        w.put("updated_by", "p.planner");
        w.put("version", 1);
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("event_id", id(eventId));
        e.put("schema_version", 1);
        e.put("event_type", type);
        e.put("occurred_at", t(occurred));
        e.put("work_order", w);
        return json.writeValueAsString(e);
    }

    private void opened(String c, String machine, String facility, String alarm) {
        recommendations.onMessage(rec(c + "-opened", "recommendation_opened", alarm, c, machine, facility,
                "PENDING_APPROVAL", alarm, null, null));
    }

    private void decided(String c, String machine, String facility, String alarm, String at, boolean approve) {
        recommendations.onMessage(rec(c + "-decided", approve ? "recommendation_approved" : "recommendation_rejected",
                at, c, machine, facility, approve ? "APPROVED" : "REJECTED", alarm, "p.planner", at));
    }

    private void work(String c, String event, String type, String at, String machine, String status,
                      String assignee, String day) {
        workOrders.onMessage(wo(c + "-" + event, type, at, c, machine, facilityOf(machine), status, assignee, day));
    }

    private static String facilityOf(String machine) {
        return "M-3".equals(machine) ? "plant-2" : "plant-1";
    }

    @BeforeAll
    void replayTheWeek() {
        // A: the work order stream is ahead of the recommendation stream.
        work("A", "open", "work_order_opened", "15T10:00", "M-1", "OPEN", null, null);
        work("A", "sched", "work_order_scheduled", "15T11:00", "M-1", "SCHEDULED", "t.anna", "16");
        opened("A", "M-1", "plant-1", "15T08:00");
        decided("A", "M-1", "plant-1", "15T08:00", "15T10:00", true);
        work("A", "start", "work_order_in_progress", "16T08:00", "M-1", "IN_PROGRESS", "t.anna", "16");
        work("A", "done", "work_order_completed", "16T12:00", "M-1", "COMPLETED", "t.anna", "16");
        work("A", "done", "work_order_completed", "16T12:00", "M-1", "COMPLETED", "t.anna", "16"); // redelivered

        opened("B", "M-1", "plant-1", "17T00:00");
        decided("B", "M-1", "plant-1", "17T00:00", "17T06:00", false);

        opened("C", "M-2", "plant-1", "18T00:00");
        decided("C", "M-2", "plant-1", "18T00:00", "18T04:00", true);
        work("C", "open", "work_order_opened", "18T04:00", "M-2", "OPEN", null, null);
        work("C", "sched", "work_order_scheduled", "18T05:00", "M-2", "SCHEDULED", "t.ben", "19");

        opened("D", "M-2", "plant-1", "18T12:00");
        decided("D", "M-2", "plant-1", "18T12:00", "18T20:00", true);
        work("D", "open", "work_order_opened", "18T20:00", "M-2", "OPEN", null, null);
        work("D", "cancel", "work_order_cancelled", "19T09:00", "M-2", "CANCELLED", null, null);

        opened("E", "M-3", "plant-2", "19T00:00");
        decided("E", "M-3", "plant-2", "19T00:00", "19T01:00", true);
        work("E", "open", "work_order_opened", "19T01:00", "M-3", "OPEN", null, null);
        work("E", "sched", "work_order_scheduled", "19T02:00", "M-3", "SCHEDULED", "t.ben", "19");
        work("E", "start", "work_order_in_progress", "20T06:00", "M-3", "IN_PROGRESS", "t.ben", "19");
        work("E", "done", "work_order_completed", "20T09:00", "M-3", "COMPLETED", "t.ben", "19");

        opened("F", "M-3", "plant-2", "20T08:00");

        opened("G", "M-1", "plant-1", "01T00:00");
        decided("G", "M-1", "plant-1", "01T00:00", "01T02:00", true);
        work("G", "sched", "work_order_scheduled", "01T03:00", "M-1", "SCHEDULED", "t.anna", "02");
        work("G", "start", "work_order_in_progress", "02T08:00", "M-1", "IN_PROGRESS", "t.anna", "02");
    }

    @Test
    void outOfOrderAndRepeatedEventsAreFoldedIntoOneFactPerCase() {
        assertThat(jdbc.sql("select count(*) from case_fact").query(Long.class).single()).isEqualTo(7);
        assertThat(jdbc.sql("select count(*) from processed_event").query(Long.class).single()).isEqualTo(27);
        Map<String, Object> a = jdbc.sql("select * from case_fact where recommendation_id = :id")
                .param("id", id("A")).query().singleRow();
        assertThat(a.get("status")).isEqualTo("COMPLETED");
        assertThat(a.get("decision")).isEqualTo("APPROVED");
        assertThat(a.get("decided_by")).isEqualTo("p.planner");
        assertThat(a.get("facility_id")).isEqualTo("plant-1");
        assertThat(a.get("assignee")).isEqualTo("t.anna");
        assertThat(a.get("work_order_id")).isEqualTo(id("wo-A"));
    }

    @Test
    void summaryOfTheLastSevenDays() throws Exception {
        mvc.perform(get("/api/v1/reliability/summary").param("days", "7").with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period_days").value(7))
                .andExpect(jsonPath("$.from").value("2026-03-14"))
                .andExpect(jsonPath("$.to").value("2026-03-20"))
                .andExpect(jsonPath("$.alarms").value(6))
                .andExpect(jsonPath("$.decided").value(5))
                .andExpect(jsonPath("$.approved").value(4))
                .andExpect(jsonPath("$.rejected").value(1))
                .andExpect(jsonPath("$.approval_rate").value(0.8))
                .andExpect(jsonPath("$.completed").value(2))
                .andExpect(jsonPath("$.cancelled").value(1))
                .andExpect(jsonPath("$.open_work").value(2))
                .andExpect(jsonPath("$.overdue_now").value(1))
                .andExpect(jsonPath("$.mean_hours_to_decision").value(4.2))
                .andExpect(jsonPath("$.median_hours_to_decision").value(4.0))
                .andExpect(jsonPath("$.mean_hours_to_repair").value(3.5))
                .andExpect(jsonPath("$.mean_hours_alarm_to_fixed").value(30.5))
                .andExpect(jsonPath("$.on_time_rate").value(0.5));
    }

    @Test
    void emptyPeriodHasZeroCountsAndNoRates() throws Exception {
        // Only F's alarm (today 08:00) falls in a one-day window... and E's completion.
        mvc.perform(get("/api/v1/reliability/summary").param("days", "1").with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-03-20"))
                .andExpect(jsonPath("$.alarms").value(1))
                .andExpect(jsonPath("$.decided").value(0))
                .andExpect(jsonPath("$.approval_rate").value(nullValue()))
                .andExpect(jsonPath("$.mean_hours_to_decision").value(nullValue()))
                .andExpect(jsonPath("$.median_hours_to_decision").value(nullValue()))
                .andExpect(jsonPath("$.completed").value(1))
                .andExpect(jsonPath("$.mean_hours_to_repair").value(3.0))
                .andExpect(jsonPath("$.on_time_rate").value(0.0));
    }

    @Test
    void trendHasEveryDayOldestFirst() throws Exception {
        mvc.perform(get("/api/v1/reliability/trend").param("days", "7").with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(7)))
                .andExpect(jsonPath("$[*].day").value(contains("2026-03-14", "2026-03-15", "2026-03-16",
                        "2026-03-17", "2026-03-18", "2026-03-19", "2026-03-20")))
                .andExpect(jsonPath("$[*].alarms").value(contains(0, 1, 0, 1, 2, 1, 1)))
                .andExpect(jsonPath("$[*].completed").value(contains(0, 0, 1, 0, 0, 0, 1)));
        mvc.perform(get("/api/v1/reliability/trend").with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(30)))
                .andExpect(jsonPath("$[0].day").value("2026-02-19"));
    }

    @Test
    void machinesMostTroubledFirst() throws Exception {
        mvc.perform(get("/api/v1/reliability/machines").param("days", "7").with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].machine_id").value(contains("M-1", "M-3", "M-2")))
                .andExpect(jsonPath("$[0].facility_id").value("plant-1"))
                .andExpect(jsonPath("$[0].alarms").value(2))
                .andExpect(jsonPath("$[0].completed").value(1))
                .andExpect(jsonPath("$[0].repair_hours").value(4.0))
                .andExpect(jsonPath("$[0].mean_hours_between_alarms").value(40.0))
                .andExpect(jsonPath("$[0].last_alarm_at").value("2026-03-17T00:00:00Z"))
                .andExpect(jsonPath("$[1].facility_id").value("plant-2"))
                .andExpect(jsonPath("$[1].repair_hours").value(3.0))
                .andExpect(jsonPath("$[1].mean_hours_between_alarms").value(32.0))
                .andExpect(jsonPath("$[1].last_alarm_at").value("2026-03-20T08:00:00Z"))
                .andExpect(jsonPath("$[2].completed").value(0))
                .andExpect(jsonPath("$[2].repair_hours").value(0.0))
                .andExpect(jsonPath("$[2].mean_hours_between_alarms").value(12.0));
        mvc.perform(get("/api/v1/reliability/machines").param("days", "7").param("limit", "1").with(viewer()))
                .andExpect(jsonPath("$", hasSize(1)));
        // A single alarm has no spacing.
        mvc.perform(get("/api/v1/reliability/machines").param("days", "1").with(viewer()))
                .andExpect(jsonPath("$[*].machine_id").value(contains("M-3")))
                .andExpect(jsonPath("$[0].alarms").value(1))
                .andExpect(jsonPath("$[0].mean_hours_between_alarms").value(nullValue()));
    }

    @Test
    void techniciansLoadAndDelivery() throws Exception {
        mvc.perform(get("/api/v1/reliability/technicians").param("days", "7").with(viewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].assignee").value(contains("t.anna", "t.ben")))
                .andExpect(jsonPath("$[0].scheduled").value(0))
                .andExpect(jsonPath("$[0].in_progress").value(1))
                .andExpect(jsonPath("$[0].completed").value(1))
                .andExpect(jsonPath("$[0].mean_hours_to_repair").value(4.0))
                .andExpect(jsonPath("$[0].on_time_rate").value(1.0))
                .andExpect(jsonPath("$[1].scheduled").value(1))
                .andExpect(jsonPath("$[1].in_progress").value(0))
                .andExpect(jsonPath("$[1].completed").value(1))
                .andExpect(jsonPath("$[1].mean_hours_to_repair").value(3.0))
                .andExpect(jsonPath("$[1].on_time_rate").value(0.0));
    }

    @Test
    void periodIsValidatedAndReadsNeedASignedInUser() throws Exception {
        for (String path : new String[] {"summary", "trend", "machines", "technicians"}) {
            mvc.perform(get("/api/v1/reliability/" + path).param("days", "0").with(viewer()))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/api/v1/reliability/" + path).param("days", "366").with(viewer()))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/api/v1/reliability/" + path)).andExpect(status().isUnauthorized());
        }
        mvc.perform(get("/api/v1/reliability/machines").param("limit", "201").with(viewer()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unusableEventsAreDeadLetteredAndUnknownTypesSkipped() {
        assertThatThrownBy(() -> recommendations.onMessage("nonsense")).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> recommendations.onMessage(
                "{\"event_id\": \"" + UUID.randomUUID() + "\", \"event_type\": \"recommendation_opened\"}"))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> workOrders.onMessage("{\"event_type\": \"work_order_opened\", \"work_order\": {}}"))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> workOrders.onMessage("{\"event_id\": \"not-a-uuid\"}"))
                .isInstanceOf(InvalidEventException.class);
        long before = jdbc.sql("select count(*) from processed_event").query(Long.class).single();
        workOrders.onMessage("{\"event_id\": \"" + UUID.randomUUID() + "\", \"event_type\": \"work_order_archived\"}");
        assertThat(jdbc.sql("select count(*) from processed_event").query(Long.class).single()).isEqualTo(before);
    }
}
