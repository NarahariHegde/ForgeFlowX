package io.forgeflow.machinehealth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.forgeflow.machinehealth.adapter.kafka.PredictionListener;
import io.forgeflow.machinehealth.adapter.kafka.TelemetryListener;
import io.forgeflow.machinehealth.application.RecommendationService;
import io.forgeflow.machinehealth.application.port.RecommendationRepository;
import io.forgeflow.machinehealth.domain.RecommendationStatus;
import io.forgeflow.platform.kafka.InvalidEventException;
import io.forgeflow.platform.web.ConflictException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The whole service against a real PostgreSQL (Flyway schema included), without a broker:
 * events are handed to the listeners exactly as the scorer publishes them, and the outbox
 * table shows what would be sent.
 */
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "forgeflow.outbox.relay-enabled=false"})
class MachineHealthIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired PredictionListener predictions;
    @Autowired TelemetryListener telemetry;
    @Autowired RecommendationService recommendations;
    @Autowired RecommendationRepository repository;
    @Autowired JdbcClient jdbc;

    private static RequestPostProcessor user(String name, String... roles) {
        return jwt().jwt(token -> token.subject(name))
                .authorities(Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                        .toArray(GrantedAuthority[]::new));
    }

    /** Field for field what forgeflow_intel.streaming.pipeline emits. */
    private static String predictionEvent(String machineId, String windowEnd, String alertState) {
        return """
                {"event_id": "%1$s-%2$s", "schema_version": 1, "machine_id": "%1$s", "facility_id": "plant-7",
                 "window_start": "2026-03-01T00:00:00Z", "window_end": "%2$s", "score": 8.25, "threshold": 4.1,
                 "is_anomalous": true, "alert_state": "%3$s", "model_name": "machine-anomaly",
                 "model_version": "v2", "feature_set_version": 1, "baseline": "fleet",
                 "top_contributors": [{"feature": "bearing_temp_c__mean", "robust_z": 6.3}],
                 "data_quality": {"valid_fraction": 0.97}, "produced_at": "2026-03-01T00:31:00Z"}
                """.formatted(machineId, windowEnd, alertState);
    }

    private List<String> outboxEventTypes(String machineId) {
        return jdbc.sql("select payload ->> 'event_type' from outbox where msg_key = :key order by id")
                .param("key", machineId).query(String.class).list();
    }

    @Test
    void alarmBecomesAPendingRecommendationThatOnlyAPlannerCanDecideOnce() throws Exception {
        predictions.onMessage(predictionEvent("A-1", "2026-03-01T00:29:00Z", "suspect"));
        predictions.onMessage(predictionEvent("A-1", "2026-03-01T00:59:00Z", "alarm"));
        predictions.onMessage(predictionEvent("A-1", "2026-03-01T00:59:00Z", "alarm")); // redelivery

        mvc.perform(get("/api/v1/machines/A-1/health").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AT_RISK"))
                .andExpect(jsonPath("$.source").value("MODEL"))
                .andExpect(jsonPath("$.model_version").value("v2"))
                .andExpect(jsonPath("$.top_contributors[0].robust_z").value(6.3));

        var pending = recommendations.list(RecommendationStatus.PENDING_APPROVAL, 50, 0).stream()
                .filter(r -> r.machineId().equals("A-1")).toList();
        assertThat(pending).hasSize(1);
        UUID id = pending.getFirst().id();
        assertThat(pending.getFirst().summary()).isEqualTo("Inspect machine A-1: persistent anomaly led by"
                + " bearing_temp_c__mean (machine still compared to fleet baseline)");

        String approve = "/api/v1/recommendations/" + id + "/approve";
        String body = "{\"note\": \"schedule for Friday\"}";
        mvc.perform(post(approve).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(approve).with(user("v.viewer")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(approve).with(user("m.planner", "maintenance-planner"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decision.decided_by").value("m.planner"))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(post("/api/v1/recommendations/" + id + "/reject").with(user("x.other", "maintenance-planner"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\": \"no\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString("already APPROVED")));
        mvc.perform(post("/api/v1/recommendations/" + UUID.randomUUID() + "/approve")
                        .with(user("m.planner", "maintenance-planner"))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());

        // State change and event were committed together, exactly once each.
        assertThat(outboxEventTypes("A-1")).containsExactly("recommendation_opened", "recommendation_approved");
    }

    @Test
    void scoreTrendAndPerMachineListsShowHowAMachineGotHere() throws Exception {
        predictions.onMessage(predictionEvent("D-4", "2026-03-01T00:29:00Z", "normal"));
        predictions.onMessage(predictionEvent("D-4", "2026-03-01T00:59:00Z", "suspect"));
        predictions.onMessage(predictionEvent("D-4", "2026-03-01T01:29:00Z", "alarm"));
        predictions.onMessage(predictionEvent("D-4", "2026-03-01T01:29:00Z", "alarm")); // redelivery

        mvc.perform(get("/api/v1/machines/D-4/predictions").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[*].alert_state").value(contains("normal", "suspect", "alarm")))
                .andExpect(jsonPath("$[0].window_end").value("2026-03-01T00:29:00Z"))
                .andExpect(jsonPath("$[2].score").value(8.25))
                .andExpect(jsonPath("$[2].threshold").value(4.1))
                .andExpect(jsonPath("$[2].model_version").value("v2"));
        mvc.perform(get("/api/v1/machines/D-4/predictions").param("limit", "1").with(user("v.viewer")))
                .andExpect(jsonPath("$[*].alert_state").value(contains("alarm")));
        mvc.perform(get("/api/v1/machines/nobody/predictions").with(user("v.viewer")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/machines/D-4/predictions").param("limit", "0").with(user("v.viewer")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/machines/D-4/predictions")).andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/recommendations").param("machine_id", "D-4").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].machine_id").value("D-4"))
                .andExpect(jsonPath("$[0].status").value("PENDING_APPROVAL"));
        mvc.perform(get("/api/v1/recommendations").param("machine_id", "D-4").param("status", "REJECTED")
                        .with(user("v.viewer")))
                .andExpect(jsonPath("$.length()").value(0));

        mvc.perform(get("/api/v1/recommendations/summary").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.by_status.PENDING_APPROVAL").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.by_status.REJECTED").isNumber())
                .andExpect(jsonPath("$.oldest_pending_since").isString());
    }

    @Test
    void aStaleCopyCannotOverwriteANewerDecision() {
        predictions.onMessage(predictionEvent("C-3", "2026-03-01T00:29:00Z", "alarm"));
        var stale = recommendations.list(RecommendationStatus.PENDING_APPROVAL, 50, 0).stream()
                .filter(r -> r.machineId().equals("C-3")).findFirst().orElseThrow();
        recommendations.decide(stale.id(), true, "m.planner", null);

        assertThatThrownBy(() -> repository.update(stale.decide(false, "late.planner", "too late", Instant.now())))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void telemetryOnlyMachineIsAssessedByTheConfiguredStaticLimits() throws Exception {
        telemetry.onMessage("not json at all");
        telemetry.onMessage("""
                {"schema_version": 1, "machine_id": "B-9", "facility_id": "plant-7", "seq": 4, "ts": 1772323200,
                 "sensors": {"vibration_rms_mm_s": 1.9, "bearing_temp_c": 97.5, "motor_current_a": null,
                             "hydraulic_pressure_bar": 151.0, "spindle_rpm": 1800.0}}
                """);

        mvc.perform(get("/api/v1/machines/B-9/health").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WATCH"))
                .andExpect(jsonPath("$.source").value("RULES"))
                .andExpect(jsonPath("$.reason", containsString("bearing_temp_c=97.5")));
        mvc.perform(get("/api/v1/machines/unknown/health").with(user("v.viewer"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/machines")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/recommendations").param("limit", "5000").with(user("v.viewer")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    @Test
    void malformedPredictionIsRejectedForTheDeadLetterTopic() {
        assertThatThrownBy(() -> predictions.onMessage("{\"machine_id\": \"A-1\"}"))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> predictions.onMessage("{\"event_id\": \"e\", \"machine_id\": \"A-1\","
                + " \"window_end\": \"2026-03-01T00:59:00Z\", \"alert_state\": \"panic\"}"))
                .isInstanceOf(InvalidEventException.class);
    }
}
