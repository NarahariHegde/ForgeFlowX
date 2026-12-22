package io.forgeflow.machinehealth;

import io.forgeflow.machinehealth.domain.RuleBasedAssessor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Fails the start-up, not a request at 3 a.m., when the configuration is incomplete.
 *
 * @param predictionHistoryRetention how long scored windows are kept for the score trend (wall-clock time)
 */
@Validated
@ConfigurationProperties("machine-health")
public record MachineHealthProperties(
        @NotNull Duration maxPredictionAge,
        @NotEmpty Map<String, RuleBasedAssessor.Limit> limits,
        @NotNull @Valid Topics topics,
        @DefaultValue("30d") @NotNull Duration predictionHistoryRetention) {

    public record Topics(@NotBlank String predictions, @NotBlank String telemetry, @NotBlank String recommendations) {
    }
}
