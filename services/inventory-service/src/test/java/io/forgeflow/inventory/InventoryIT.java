package io.forgeflow.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.forgeflow.inventory.adapter.kafka.WorkOrderListener;
import io.forgeflow.inventory.application.PartService;
import io.forgeflow.inventory.application.ReservationService;
import io.forgeflow.inventory.domain.Part;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.springframework.test.web.servlet.ResultActions;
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
class InventoryIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired WorkOrderListener workOrders;
    @Autowired PartService parts;
    @Autowired ReservationService reservations;
    @Autowired JdbcClient jdbc;

    private static RequestPostProcessor user(String name, String... roles) {
        return jwt().jwt(token -> token.subject(name))
                .authorities(Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                        .toArray(GrantedAuthority[]::new));
    }

    private static final RequestPostProcessor STORE = user("s.store", "storekeeper");
    private static final RequestPostProcessor PLANNER = user("p.planner", "maintenance-planner");

    private static String workOrderEvent(String type, UUID id, String status, int version) {
        return """
                {"event_id": "%s", "schema_version": 1, "event_type": "%s", "occurred_at": "2026-12-01T08:00:00Z",
                 "work_order": {"id": "%s", "recommendation_id": "%s", "machine_id": "PRESS-4", "facility_id": "plant-7",
                                "summary": "Replace bearing", "priority": "HIGH", "status": "%s",
                                "updated_by": "t.tech", "updated_at": "2026-12-01T08:00:0%dZ", "version": %d,
                                "some_future_field": {"ignored": true}}}
                """.formatted(UUID.randomUUID(), type, id, UUID.randomUUID(), status, version, version);
    }

    private ResultActions createPart(String partNumber, long onHand, long reorderPoint) throws Exception {
        return mvc.perform(post("/api/v1/parts").with(STORE).contentType(MediaType.APPLICATION_JSON).content("""
                {"part_number": "%s", "name": "Bearing 6204", "unit": "pcs", "location": "A-01",
                 "reorder_point": %d, "on_hand": %d}
                """.formatted(partNumber, reorderPoint, onHand)));
    }

    private ResultActions reserve(RequestPostProcessor who, UUID workOrder, String partNumber, long quantity)
            throws Exception {
        return mvc.perform(post("/api/v1/reservations").with(who).contentType(MediaType.APPLICATION_JSON).content("""
                {"work_order_id": "%s", "part_number": "%s", "quantity": %d}
                """.formatted(workOrder, partNumber, quantity)));
    }

    private UUID openWorkOrder() {
        UUID id = UUID.randomUUID();
        workOrders.onMessage(workOrderEvent("work_order_opened", id, "OPEN", 0));
        return id;
    }

    private List<String> outboxEvents(String partNumber) {
        return jdbc.sql("select payload ->> 'event_type' from outbox where msg_key = :key order by id")
                .param("key", partNumber).query(String.class).list();
    }

    @Test
    void storekeeperManagesStockAndOthersMayOnlyLook() throws Exception {
        createPart("BRG-6204", 10, 2)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/parts/BRG-6204"))
                .andExpect(jsonPath("$.available").value(10))
                .andExpect(jsonPath("$.low_stock").value(false))
                .andExpect(jsonPath("$.updated_by").value("s.store"));
        createPart("BRG-6204", 1, 1).andExpect(status().isConflict());
        createPart("bad part", 1, 1).andExpect(status().isBadRequest());

        mvc.perform(post("/api/v1/parts").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/parts/BRG-6204/receipts").with(user("v.viewer"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\": 5}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/parts/BRG-6204/receipts").with(user("t.tech", "technician"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\": 5}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/parts/BRG-6204/receipts").with(STORE)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\": 5, \"note\": \"PO-1001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.on_hand").value(15))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(post("/api/v1/parts/BRG-6204/receipts").with(STORE)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\": 0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/parts/BRG-6204/adjustments").with(STORE)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"counted_on_hand\": 12}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/parts/BRG-6204/adjustments").with(STORE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"counted_on_hand\": 12, \"note\": \"stocktake: 3 damaged\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.on_hand").value(12))
                .andExpect(jsonPath("$.version").value(2));

        String rename = """
                {"name": "Deep groove bearing 6204", "unit": "pcs", "location": "B-07", "reorder_point": 4, "version": %d}
                """;
        mvc.perform(put("/api/v1/parts/BRG-6204").with(STORE).contentType(MediaType.APPLICATION_JSON)
                        .content(rename.formatted(2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.location").value("B-07"))
                .andExpect(jsonPath("$.version").value(3));
        mvc.perform(put("/api/v1/parts/BRG-6204").with(STORE).contentType(MediaType.APPLICATION_JSON)
                        .content(rename.formatted(2)))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/v1/parts/BRG-6204/movements").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].kind").value("ADJUSTED"))
                .andExpect(jsonPath("$[0].quantity").value(3))
                .andExpect(jsonPath("$[0].on_hand_after").value(12))
                .andExpect(jsonPath("$[0].note").value("stocktake: 3 damaged"))
                .andExpect(jsonPath("$[1].kind").value("RECEIVED"))
                .andExpect(jsonPath("$[1].note").value("PO-1001"))
                .andExpect(jsonPath("$[2].kind").value("RECEIVED"))
                .andExpect(jsonPath("$[2].quantity").value(10));
        mvc.perform(get("/api/v1/parts").param("q", "groove").with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].part_number").value("BRG-6204"));
        mvc.perform(get("/api/v1/parts/NOPE-1").with(user("v.viewer"))).andExpect(status().isNotFound());

        assertThat(outboxEvents("BRG-6204"))
                .containsExactly("part_created", "stock_changed", "stock_changed", "part_updated");
    }

    @Test
    void partsAreReservedForActiveWorkAndConsumedWhenItIsDone() throws Exception {
        createPart("SEAL-20", 5, 0).andExpect(status().isCreated());
        UUID workOrder = openWorkOrder();

        reserve(user("v.viewer"), workOrder, "SEAL-20", 1).andExpect(status().isForbidden());
        reserve(PLANNER, UUID.randomUUID(), "SEAL-20", 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("is not known yet")));
        reserve(PLANNER, workOrder, "NOPE-1", 1).andExpect(status().isNotFound());
        reserve(PLANNER, workOrder, "SEAL-20", 6)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("only 5 pcs of SEAL-20 available"));
        reserve(PLANNER, workOrder, "SEAL-20", 3)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RESERVED"))
                .andExpect(jsonPath("$.part_name").value("Bearing 6204"))
                .andExpect(jsonPath("$.unit").value("pcs"))
                .andExpect(jsonPath("$.reserved_by").value("p.planner"));
        reserve(user("t.tech", "technician"), workOrder, "SEAL-20", 1).andExpect(status().isCreated());
        mvc.perform(get("/api/v1/parts/SEAL-20").with(user("v.viewer")))
                .andExpect(jsonPath("$.reserved").value(4))
                .andExpect(jsonPath("$.available").value(1));

        String completed = workOrderEvent("work_order_completed", workOrder, "COMPLETED", 3);
        workOrders.onMessage(completed);
        workOrders.onMessage(completed); // redelivery must not consume twice
        // an older event arriving late does not reopen the work order
        workOrders.onMessage(workOrderEvent("work_order_scheduled", workOrder, "SCHEDULED", 1));

        mvc.perform(get("/api/v1/parts/SEAL-20").with(user("v.viewer")))
                .andExpect(jsonPath("$.on_hand").value(1))
                .andExpect(jsonPath("$.reserved").value(0));
        mvc.perform(get("/api/v1/reservations").param("work_order_id", workOrder.toString()).with(user("v.viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].quantity").value(3))
                .andExpect(jsonPath("$[0].status").value("CONSUMED"))
                .andExpect(jsonPath("$[0].closed_by").value("t.tech"))
                .andExpect(jsonPath("$[1].status").value("CONSUMED"));
        reserve(PLANNER, workOrder, "SEAL-20", 1).andExpect(status().isConflict());

        String id = jdbc.sql("select id::text from reservation where work_order_id = :wo limit 1")
                .param("wo", workOrder).query(String.class).single();
        mvc.perform(delete("/api/v1/reservations/" + id).with(PLANNER)).andExpect(status().isConflict());
        assertThat(jdbc.sql("select kind from stock_movement where part_number = 'SEAL-20' order by id")
                .query(String.class).list())
                .containsExactly("RECEIVED", "RESERVED", "RESERVED", "CONSUMED", "CONSUMED");
    }

    @Test
    void cancelledWorkAndManualReleaseGivePartsBack() throws Exception {
        createPart("FLT-10", 8, 0).andExpect(status().isCreated());
        UUID cancelled = openWorkOrder();
        UUID other = openWorkOrder();
        reserve(PLANNER, cancelled, "FLT-10", 2).andExpect(status().isCreated());
        String manual = reserve(PLANNER, other, "FLT-10", 3).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String manualId = manual.replaceAll(".*\"id\"\\s*:\\s*\"([^\"]+)\".*", "$1");

        workOrders.onMessage(workOrderEvent("work_order_cancelled", cancelled, "CANCELLED", 2));
        mvc.perform(delete("/api/v1/reservations/" + manualId).with(user("v.viewer")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/reservations/" + manualId).with(user("t.tech", "technician")))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/reservations/" + manualId).with(PLANNER)).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/reservations/" + UUID.randomUUID()).with(PLANNER))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/parts/FLT-10").with(user("v.viewer")))
                .andExpect(jsonPath("$.on_hand").value(8))
                .andExpect(jsonPath("$.reserved").value(0));
        mvc.perform(get("/api/v1/reservations").param("work_order_id", cancelled.toString()).with(user("v.viewer")))
                .andExpect(jsonPath("$[0].status").value("RELEASED"));
        mvc.perform(post("/api/v1/parts/FLT-10/adjustments").with(STORE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"counted_on_hand\": 1, \"note\": \"count\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void lowStockIsAnnouncedOnceWhenTheReorderPointIsCrossed() throws Exception {
        createPart("BELT-A42", 10, 3).andExpect(status().isCreated());
        UUID workOrder = openWorkOrder();
        reserve(PLANNER, workOrder, "BELT-A42", 6).andExpect(status().isCreated()); // 4 free: fine
        reserve(PLANNER, workOrder, "BELT-A42", 1).andExpect(status().isCreated()); // 3 free: low
        reserve(PLANNER, workOrder, "BELT-A42", 1).andExpect(status().isCreated()); // still low

        mvc.perform(get("/api/v1/parts").param("low_stock", "true").with(user("v.viewer")))
                .andExpect(jsonPath("$[?(@.part_number == 'BELT-A42')].low_stock").value(true));
        assertThat(outboxEvents("BELT-A42")).filteredOn("part_low_stock"::equals).hasSize(1);

        mvc.perform(post("/api/v1/parts/BELT-A42/receipts").with(STORE)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\": 20}"))
                .andExpect(jsonPath("$.low_stock").value(false));
        assertThat(outboxEvents("BELT-A42")).endsWith("stock_changed", "part_restocked");
        assertThat(jdbc.sql("""
                        select payload -> 'part' ->> 'available' from outbox
                        where msg_key = 'BELT-A42' and payload ->> 'event_type' = 'part_low_stock'""")
                .query(String.class).single()).isEqualTo("3");
    }

    @Test
    void concurrentReservationsNeverOversell() throws Exception {
        parts.create("GEAR-Z30", new Part.Description("Gear", "pcs", null, 0), 10, "s.store");
        UUID workOrder = openWorkOrder();

        List<Callable<Boolean>> attempts = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            attempts.add(() -> {
                try {
                    reservations.reserve(workOrder, "GEAR-Z30", 1, "p.planner");
                    return true;
                } catch (IllegalStateException e) {
                    return false;
                }
            });
        }
        long succeeded;
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            List<Future<Boolean>> results = pool.invokeAll(attempts);
            succeeded = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    succeeded++;
                }
            }
        }
        assertThat(succeeded).isEqualTo(10);
        Part part = parts.get("GEAR-Z30");
        assertThat(part.reserved()).isEqualTo(10);
        assertThat(part.available()).isZero();
        assertThat(jdbc.sql("select count(*) from reservation where part_number = 'GEAR-Z30'")
                .query(Long.class).single()).isEqualTo(10);
    }

    @Test
    void malformedWorkOrderEventsAreDeadLettered() {
        assertThatThrownBy(() -> workOrders.onMessage("nonsense")).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> workOrders.onMessage("{\"event_type\": \"work_order_opened\"}"))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> workOrders.onMessage("{\"work_order\": {\"id\": \"" + UUID.randomUUID() + "\"}}"))
                .isInstanceOf(InvalidEventException.class);
    }
}
