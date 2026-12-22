package io.forgeflow.assetregistry;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("asset-registry")
public record AssetRegistryProperties(@NotNull @Valid Topics topics) {

    public record Topics(@NotBlank String predictions, @NotBlank String assets) {
    }
}
