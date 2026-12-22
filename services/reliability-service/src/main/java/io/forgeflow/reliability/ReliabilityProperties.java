package io.forgeflow.reliability;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("reliability")
public record ReliabilityProperties(@NotNull @Valid Topics topics,
                                    @NotNull Duration processedEventRetention,
                                    @NotNull Duration processedEventCleanupInterval) {

    public record Topics(@NotBlank String recommendations, @NotBlank String workOrders) {
    }
}
