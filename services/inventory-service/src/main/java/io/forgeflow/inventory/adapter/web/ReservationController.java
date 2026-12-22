package io.forgeflow.inventory.adapter.web;

import io.forgeflow.inventory.application.ReservationService;
import io.forgeflow.inventory.domain.ReservationLine;
import io.forgeflow.platform.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reservations")
@Tag(name = "Reservations")
class ReservationController {

    private static final String PLANNER_OR_TECHNICIAN =
            "hasAnyRole('" + Roles.MAINTENANCE_PLANNER + "', '" + Roles.TECHNICIAN + "')";

    record ReserveRequest(@NotNull UUID workOrderId,
                          @NotBlank @Size(max = 40) String partNumber,
                          @NotNull @Positive @Max(100_000) Long quantity) {
    }

    private final ReservationService service;

    ReservationController(ReservationService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Parts reserved for a work order, oldest first")
    List<ReservationLine> list(@RequestParam(name = "work_order_id") UUID workOrderId) {
        return service.forWorkOrder(workOrderId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(PLANNER_OR_TECHNICIAN)
    @Operation(summary = "Reserve parts for an open work order; consumed when it is completed")
    ReservationLine reserve(@Valid @RequestBody ReserveRequest request, Principal principal) {
        return service.reserve(request.workOrderId(), request.partNumber(), request.quantity(), principal.getName());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(PLANNER_OR_TECHNICIAN)
    @Operation(summary = "Give reserved parts back to the shelf")
    void release(@PathVariable UUID id, Principal principal) {
        service.release(id, principal.getName());
    }
}
