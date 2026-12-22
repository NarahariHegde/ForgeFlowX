package io.forgeflow.inventory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("inventory")
public record InventoryProperties(@NotNull @Valid Topics topics) {

    public record Topics(@NotBlank String workOrders, @NotBlank String parts) {
    }
}
