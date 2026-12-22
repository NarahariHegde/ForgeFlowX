package io.forgeflow.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.forgeflow.maintenance.adapter.assetregistry.HttpAssetCatalog;
import io.forgeflow.maintenance.adapter.kafka.RecommendationListener;
import io.forgeflow.maintenance.application.WorkOrderService;
import io.forgeflow.maintenance.application.port.AssetCatalog;
import io.forgeflow.maintenance.application.port.WorkOrderRepository.Filter;
import io.forgeflow.maintenance.application.port.WorkOrderRepository.Order;
import io.forgeflow.maintenance.domain.Criticality;
import io.forgeflow.maintenance.domain.WorkOrder;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "forgeflow.outbox.relay-enabled=false",
        // Nothing listens here: the real HTTP adapter must degrade, not fail.
        "maintenance.asset-registry.base-url=http://localhost:9",
        "spring.security.oauth2.client.provider.forgeflow.token-uri=http://localhost:9/token"})
class MaintenanceIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @TestConfiguration
    static class StubRegistry {
        @Bean
        @Primary
        AssetCatalog stubAssetCatalog() {
            Map<String, Criticality> known = Map.of("W-1", Criticality.CRITICAL);
            return machineId -> Optional.ofNullable(known.get(machineId));
        }
    }

    @Autowired MockMvc mvc;
    @Autowired RecommendationListener recommendations;
    @Autowired WorkOrderService workOrders;
    @Autowired HttpAssetCatalog httpAssetCatalog;
    @Autowired JdbcClient jdbc;

    private static RequestPostProcessor user(String name, String... roles) {
        return jwt().jwt(token -> token.subject(name))
                .authorities(Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                        .toArray(GrantedAuthority[]::new));
    }

    /** Field for field what machine-health-service publishes. */
    private static String event(String type, UUID recommendationId, String machineId) {
        return """
                {"event_id": "%s", "schema_version": 1, "event_type": "%s", "occurred_at": "2026-03-01T10:00:00Z",
                 "recommendation": {"id": "%s", "machine_id": "%s", "facility_id": "plant-7", "status": "APPROVED",
                   "summary": "Inspect machine %s: persistent anomaly led by hydraulic_pressure_bar",
                   "evidence": {"prediction_event_id": "p1", "score": 8.2, "threshold": 4.1},
                   "created_at": "2026-03-01T09:00:00Z",
                   "decision": {"decided_by": "m.planner", "decided_at": "2026-03-01T10:00:00Z", "note": null},
                   "version": 1}}
                """.formatted(UUID.randomUUID(), type, recommendationId, machineId, machineId);
    }

    private WorkOrder only(String machineId) {
        var matches = workOrders.list(Filter.ALL, Order.PRIORITY, 200, 0).stream().filter(w -> w.machineId().equals(machineId)).toList();
        assertThat(matches).hasSize(1);
        return matches.getFirst();
    }

    @Test
    void approvalBecomesExactlyOneWorkOrderThatIsWorkedToCompletion() throws Exception {
        UUID recommendation = UUID.randomUUID();
        recommendations.onMessage(event("recommendation_opened", recommendation, "W-1"));
        assertThat(workOrders.list(Filter.ALL, Order.PRIORITY, 200, 0)).noneMatch(w -> w.machineId().equals("W-1"));
        recommendations.onMessage(event("recommendation_approved", recommendation, "W-1"));
        recommendations.onMessage(event("recommendation_approved", recommendation, "W-1")); // redelivery

        WorkOrder order = only("W-1");
        assertThat(order.priority().name()).isEqualTo("URGENT");
        assertThat(order.approvedBy()).isEqualTo("m.planner");
        String base = "/api/v1/work-orders/" + order.id();
        String schedule = "{\"assignee\": \"t.tech\", \"scheduled_for\": \"" + LocalDate.now().plusDays(1) + "\"}";

        mvc.perform(get(base)).andExpect(status().isUnauthorized());
        mvc.perform(post(base + "/schedule").with(user("t.tech", "technician"))
                        .contentType(MediaType.APPLICATION_JSON).content(schedule))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/start").with(user("t.tech", "technician")))
                .andExpect(status().isConflict()); // not scheduled yet
        mvc.perform(post(base + "/schedule").with(user("m.planner", "maintenance-planner"))
                        .contentType(MediaType.APPLICATION_JSON).content(schedule))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.assignee").value("t.tech"));
        mvc.perform(post(base + "/start").with(user("t.tech", "technician")))
                .andExpect(status().isOk());
        mvc.perform(post(base + "/complete").with(user("t.tech", "technician"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\": \" \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(base + "/complete").with(user("t.tech", "technician"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\": \"replaced hydraulic seal\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.updated_by").value("t.tech"))
                .andExpect(jsonPath("$.version").value(3));
        mvc.perform(post(base + "/cancel").with(user("m.planner", "maintenance-planner"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\": \"too late\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/work-orders").param("status", "COMPLETED").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.machine_id == 'W-1')].closing_note").value("replaced hydraulic seal"));

        assertThat(jdbc.sql("select payload ->> 'event_type' from outbox where msg_key = 'W-1' order by id")
                .query(String.class).list()).containsExactly("work_order_opened", "work_order_scheduled",
                "work_order_in_progress", "work_order_completed");
    }

    @Test
    void historyRecordsEveryStepWithItsActorAndListsCanBeNarrowedDown() throws Exception {
        UUID recommendation = UUID.randomUUID();
        recommendations.onMessage(event("recommendation_approved", recommendation, "H-1"));
        WorkOrder order = only("H-1");
        String base = "/api/v1/work-orders/" + order.id();
        String planner = "m.planner";
        mvc.perform(post(base + "/schedule").with(user(planner, "maintenance-planner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\": \"t.tech\", \"scheduled_for\": \"" + LocalDate.now().plusDays(1) + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(post(base + "/schedule").with(user(planner, "maintenance-planner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\": \"u.tech\", \"scheduled_for\": \"" + LocalDate.now().plusDays(2) + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(post(base + "/start").with(user("u.tech", "technician"))).andExpect(status().isOk());

        mvc.perform(get(base + "/history").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[*].kind").value(contains("OPENED", "SCHEDULED", "RESCHEDULED", "STARTED")))
                .andExpect(jsonPath("$[*].sequence").value(contains(0, 1, 2, 3)))
                .andExpect(jsonPath("$[0].actor").value(WorkOrder.INTAKE_ACTOR))
                .andExpect(jsonPath("$[1].assignee").value("t.tech"))
                .andExpect(jsonPath("$[2].assignee").value("u.tech"))
                .andExpect(jsonPath("$[2].actor").value(planner))
                .andExpect(jsonPath("$[3].actor").value("u.tech"))
                .andExpect(jsonPath("$[3].status").value("IN_PROGRESS"));
        mvc.perform(get("/api/v1/work-orders/" + UUID.randomUUID() + "/history").with(user("v.viewer")))
                .andExpect(status().isNotFound());
        mvc.perform(get(base + "/history")).andExpect(status().isUnauthorized());

        // One case is found by the recommendation it came from; several statuses can be asked for at once.
        mvc.perform(get("/api/v1/work-orders").param("recommendation_id", recommendation.toString())
                        .with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(order.id().toString()));
        mvc.perform(get("/api/v1/work-orders").param("machine_id", "H-1").param("status", "OPEN,IN_PROGRESS")
                        .with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].machine_id").value(contains("H-1")));
        mvc.perform(get("/api/v1/work-orders").param("machine_id", "H-1").param("status", "COMPLETED")
                        .with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/work-orders").param("sort", "RECENT").param("limit", "1").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(order.id().toString()));
        mvc.perform(get("/api/v1/work-orders").param("status", "DONE").with(user("v.viewer")))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/v1/work-orders/summary").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.by_status.IN_PROGRESS").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.by_status.CANCELLED").isNumber())
                .andExpect(jsonPath("$.active_by_priority.NORMAL").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.overdue").isNumber());
    }

    @Test
    void unknownMachineStillGetsAWorkOrderWithDefaultPriority() {
        recommendations.onMessage(event("recommendation_approved", UUID.randomUUID(), "W-unknown"));
        WorkOrder order = only("W-unknown");
        assertThat(order.priority().name()).isEqualTo("NORMAL");
        assertThat(order.priorityBasis()).contains("unavailable");
    }

    @Test
    void unreachableAssetRegistryDegradesToUnknownInsteadOfFailing() {
        assertThat(httpAssetCatalog.criticalityOf("W-1")).isEmpty();
    }

    @Test
    void approvalWithoutApproverIsDeadLettered() {
        assertThatThrownBy(() -> recommendations.onMessage(
                "{\"event_type\": \"recommendation_approved\", \"recommendation\": {\"machine_id\": \"W-1\"}}"))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> recommendations.onMessage("][")).isInstanceOf(InvalidEventException.class);
    }
}
