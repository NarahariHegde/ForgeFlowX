package io.forgeflow.maintenance.adapter.web;

import io.forgeflow.maintenance.application.WorkOrderService;
import io.forgeflow.maintenance.application.port.WorkOrderRepository;
import io.forgeflow.maintenance.domain.WorkOrder;
import io.forgeflow.maintenance.domain.WorkOrderActivity;
import io.forgeflow.maintenance.domain.WorkOrderCommand;
import io.forgeflow.maintenance.domain.WorkOrderStatus;
import io.forgeflow.maintenance.domain.WorkOrderSummary;
import io.forgeflow.platform.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Each state transition is its own endpoint, so the permission for it is explicit. */
@RestController
@RequestMapping("/api/v1/work-orders")
@Tag(name = "Work orders")
class WorkOrderController {

    private static final String PLANNER = "hasRole('" + Roles.MAINTENANCE_PLANNER + "')";
    private static final String PLANNER_OR_TECHNICIAN =
            "hasAnyRole('" + Roles.MAINTENANCE_PLANNER + "', '" + Roles.TECHNICIAN + "')";

    record ScheduleRequest(@NotBlank @Size(max = 120) String assignee, @NotNull LocalDate scheduledFor) {
    }

    record NoteRequest(@NotBlank @Size(max = 2000) String note) {
    }

    private final WorkOrderService service;

    WorkOrderController(WorkOrderService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Work orders, most urgent first (sort=RECENT: most recently changed first)",
            description = "status may be repeated or comma-separated, e.g. status=OPEN,SCHEDULED")
    List<WorkOrder> list(@RequestParam(required = false) @Nullable Set<WorkOrderStatus> status,
                         @RequestParam(name = "machine_id", required = false) @Nullable @Size(max = 200)
                         String machineId,
                         @RequestParam(name = "recommendation_id", required = false) @Nullable UUID recommendationId,
                         @RequestParam(defaultValue = "PRIORITY") WorkOrderRepository.Order sort,
                         @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
                         @RequestParam(defaultValue = "0") @Min(0) int offset) {
        var filter = new WorkOrderRepository.Filter(Objects.requireNonNullElse(status, Set.of()), machineId,
                recommendationId);
        return service.list(filter, sort, limit, offset);
    }

    @GetMapping("/summary")
    @Operation(summary = "Counts by status and, for active work orders, by priority; and how many are overdue")
    WorkOrderSummary summary() {
        return service.summary();
    }

    @GetMapping("/{id}")
    WorkOrder get(@PathVariable UUID id) {
        return service.get(id);
    }

    @GetMapping("/{id}/history")
    @Operation(summary = "Every step of the work order, oldest first: what happened, who did it and when")
    List<WorkOrderActivity> history(@PathVariable UUID id) {
        return service.history(id);
    }

    @PostMapping("/{id}/schedule")
    @PreAuthorize(PLANNER)
    @Operation(summary = "Assign a technician and a day, or reschedule (planners only)")
    WorkOrder schedule(@PathVariable UUID id, @Valid @RequestBody ScheduleRequest request, Principal principal) {
        return service.execute(id, new WorkOrderCommand.Schedule(request.assignee(), request.scheduledFor()),
                principal.getName());
    }

    @PostMapping("/{id}/start")
    @PreAuthorize(PLANNER_OR_TECHNICIAN)
    WorkOrder start(@PathVariable UUID id, Principal principal) {
        return service.execute(id, new WorkOrderCommand.Start(), principal.getName());
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize(PLANNER_OR_TECHNICIAN)
    @Operation(summary = "Close the work order with a note on what was done")
    WorkOrder complete(@PathVariable UUID id, @Valid @RequestBody NoteRequest request, Principal principal) {
        return service.execute(id, new WorkOrderCommand.Complete(request.note()), principal.getName());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(PLANNER)
    @Operation(summary = "Cancel with a reason (planners only)")
    WorkOrder cancel(@PathVariable UUID id, @Valid @RequestBody NoteRequest request, Principal principal) {
        return service.execute(id, new WorkOrderCommand.Cancel(request.note()), principal.getName());
    }
}
