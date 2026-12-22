package io.forgeflow.machinehealth.adapter.web;

import io.forgeflow.machinehealth.application.MachineHealthService;
import io.forgeflow.machinehealth.domain.MachineHealth;
import io.forgeflow.machinehealth.domain.ScorePoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/machines")
@Tag(name = "Machine health")
class MachineHealthController {

    private final MachineHealthService service;

    MachineHealthController(MachineHealthService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Current health of every known machine")
    List<MachineHealth> fleet() {
        return service.fleet();
    }

    @GetMapping("/{machineId}/health")
    @Operation(summary = "Current health of one machine, and what it is based on")
    ResponseEntity<MachineHealth> health(@PathVariable String machineId) {
        return ResponseEntity.of(service.health(machineId));
    }

    @GetMapping("/{machineId}/predictions")
    @Operation(summary = "The machine's newest anomaly scores, oldest first: how its health developed",
            description = "One point per scored window (30 minutes of telemetry); the default covers a week.")
    ResponseEntity<List<ScorePoint>> predictions(@PathVariable String machineId,
                                                 @RequestParam(defaultValue = "336") @Min(1) @Max(2000) int limit) {
        return ResponseEntity.of(service.scoreHistory(machineId, limit));
    }
}
