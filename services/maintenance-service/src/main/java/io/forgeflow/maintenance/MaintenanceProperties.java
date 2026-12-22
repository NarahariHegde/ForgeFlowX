package io.forgeflow.maintenance;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("maintenance")
public record MaintenanceProperties(@NotNull @Valid Topics topics, @NotNull @Valid AssetRegistry assetRegistry) {

    public record Topics(@NotBlank String recommendations, @NotBlank String workOrders) {
    }

    public record AssetRegistry(@NotNull URI baseUrl, @NotNull Duration connectTimeout,
                                @NotNull Duration readTimeout) {
    }
}
