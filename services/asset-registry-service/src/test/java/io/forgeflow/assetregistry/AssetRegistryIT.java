package io.forgeflow.assetregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.forgeflow.assetregistry.adapter.kafka.MachineDiscoveryListener;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.util.Arrays;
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

@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "forgeflow.outbox.relay-enabled=false"})
class AssetRegistryIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired MachineDiscoveryListener discovery;
    @Autowired JdbcClient jdbc;

    private static RequestPostProcessor user(String name, String... roles) {
        return jwt().jwt(token -> token.subject(name))
                .authorities(Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                        .toArray(GrantedAuthority[]::new));
    }

    private static String update(String criticality, String lifecycle, int version) {
        return """
                {"facility_id": "plant-7", "name": "Press 4", "criticality": "%s", "lifecycle": "%s", "version": %d}
                """.formatted(criticality, lifecycle, version);
    }

    @Test
    void machineSeenInTheStreamIsRegisteredOnceAndConfirmedByAnAdmin() throws Exception {
        String prediction = "{\"event_id\": \"e1\", \"machine_id\": \"R-1\", \"facility_id\": \"plant-7\", \"score\": 1.0}";
        discovery.onMessage(prediction);
        discovery.onMessage(prediction);

        mvc.perform(get("/api/v1/assets/R-1").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lifecycle").value("DISCOVERED"))
                .andExpect(jsonPath("$.criticality").value("MEDIUM"))
                .andExpect(jsonPath("$.version").value(0));

        mvc.perform(put("/api/v1/assets/R-1").contentType(MediaType.APPLICATION_JSON)
                        .content(update("CRITICAL", "ACTIVE", 0)))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/assets/R-1").with(user("v.viewer")).contentType(MediaType.APPLICATION_JSON)
                        .content(update("CRITICAL", "ACTIVE", 0)))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/assets/R-1").with(user("a.admin", "asset-admin"))
                        .contentType(MediaType.APPLICATION_JSON).content(update("CRITICAL", "ACTIVE", 0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.criticality").value("CRITICAL"))
                .andExpect(jsonPath("$.updated_by").value("a.admin"))
                .andExpect(jsonPath("$.version").value(1));
        // A second administrator still holding version 0 must not silently overwrite the first.
        mvc.perform(put("/api/v1/assets/R-1").with(user("b.admin", "asset-admin"))
                        .contentType(MediaType.APPLICATION_JSON).content(update("LOW", "ACTIVE", 0)))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/v1/assets/R-1").with(user("a.admin", "asset-admin"))
                        .contentType(MediaType.APPLICATION_JSON).content(update("BOGUS", "ACTIVE", 1)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/assets/nope").with(user("v.viewer"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/assets").param("facility_id", "plant-7").with(user("v.viewer")))
                .andExpect(status().isOk());

        assertThat(jdbc.sql("select payload ->> 'event_type' from outbox where msg_key = 'R-1' order by id")
                .query(String.class).list()).containsExactly("asset_discovered", "asset_updated");
    }

    @Test
    void predictionWithoutMachineIdIsDeadLettered() {
        assertThatThrownBy(() -> discovery.onMessage("{\"score\": 1}")).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> discovery.onMessage("nonsense")).isInstanceOf(InvalidEventException.class);
    }
}
