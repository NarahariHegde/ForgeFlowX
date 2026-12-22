package io.forgeflow.machinehealth.adapter.web;

import io.forgeflow.machinehealth.application.RecommendationService;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;
import io.forgeflow.machinehealth.domain.RecommendationStatus;
import io.forgeflow.machinehealth.domain.RecommendationSummary;
import io.forgeflow.platform.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.List;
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

@RestController
@RequestMapping("/api/v1/recommendations")
@Tag(name = "Maintenance recommendations")
class RecommendationController {

    private static final String PLANNER_ONLY = "hasRole('" + Roles.MAINTENANCE_PLANNER + "')";

    /** Who decided is taken from the access token, never from this body. */
    record DecisionRequest(@Nullable @Size(max = 2000) String note) {
    }

    private final RecommendationService service;

    RecommendationController(RecommendationService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Recommendations, newest first, optionally of one status and/or one machine")
    List<MaintenanceRecommendation> list(@RequestParam(required = false) @Nullable RecommendationStatus status,
                                         @RequestParam(name = "machine_id", required = false) @Nullable
                                         @Size(max = 200) String machineId,
                                         @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
                                         @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return service.list(status, machineId, limit, offset);
    }

    @GetMapping("/summary")
    @Operation(summary = "Counts by status, and since when the oldest undecided recommendation has been waiting")
    RecommendationSummary summary() {
        return service.summary();
    }

    @GetMapping("/{id}")
    MaintenanceRecommendation get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(PLANNER_ONLY)
    @Operation(summary = "Approve a pending recommendation (maintenance planners only)")
    MaintenanceRecommendation approve(@PathVariable UUID id, @Valid @RequestBody DecisionRequest request,
                                      Principal principal) {
        return service.decide(id, true, principal.getName(), request.note());
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(PLANNER_ONLY)
    @Operation(summary = "Reject a pending recommendation; a note is required (maintenance planners only)")
    MaintenanceRecommendation reject(@PathVariable UUID id, @Valid @RequestBody DecisionRequest request,
                                     Principal principal) {
        return service.decide(id, false, principal.getName(), request.note());
    }
}
