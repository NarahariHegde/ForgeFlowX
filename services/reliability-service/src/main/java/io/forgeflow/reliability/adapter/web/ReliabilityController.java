package io.forgeflow.reliability.adapter.web;

import io.forgeflow.reliability.application.ReliabilityReports;
import io.forgeflow.reliability.domain.DailyCount;
import io.forgeflow.reliability.domain.MachineReliability;
import io.forgeflow.reliability.domain.Period;
import io.forgeflow.reliability.domain.ReliabilitySummary;
import io.forgeflow.reliability.domain.TechnicianPerformance;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only KPIs; any signed-in user may see them. {@code days} counts back from today (UTC). */
@RestController
@RequestMapping("/api/v1/reliability")
@Tag(name = "Reliability")
class ReliabilityController {

    private final ReliabilityReports reports;

    ReliabilityController(ReliabilityReports reports) {
        this.reports = reports;
    }

    @GetMapping("/summary")
    @Operation(summary = "Fleet maintenance KPIs: time to decision, time to repair, on-time rate")
    ReliabilitySummary summary(@RequestParam(defaultValue = "30") @Min(1) @Max(Period.MAX_DAYS) int days) {
        return reports.summary(days);
    }

    @GetMapping("/trend")
    @Operation(summary = "Alarms raised and work completed per day, days without activity included")
    List<DailyCount> trend(@RequestParam(defaultValue = "30") @Min(1) @Max(Period.MAX_DAYS) int days) {
        return reports.trend(days);
    }

    @GetMapping("/machines")
    @Operation(summary = "Machines with alarms or completed work in the period, the most troubled first")
    List<MachineReliability> machines(@RequestParam(defaultValue = "30") @Min(1) @Max(Period.MAX_DAYS) int days,
                                      @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return reports.machines(days, limit);
    }

    @GetMapping("/technicians")
    @Operation(summary = "Each technician's current load and the work they completed in the period")
    List<TechnicianPerformance> technicians(
            @RequestParam(defaultValue = "30") @Min(1) @Max(Period.MAX_DAYS) int days) {
        return reports.technicians(days);
    }
}
