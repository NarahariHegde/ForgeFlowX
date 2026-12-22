package io.forgeflow.assetregistry.adapter.web;

import io.forgeflow.assetregistry.application.AssetService;
import io.forgeflow.assetregistry.domain.Asset;
import io.forgeflow.assetregistry.domain.Criticality;
import io.forgeflow.assetregistry.domain.Lifecycle;
import io.forgeflow.platform.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/assets")
@Tag(name = "Assets")
class AssetController {

    /** {@code version} is the version the client last read (optimistic concurrency). */
    record UpdateAssetRequest(@NotBlank @Size(max = 100) String facilityId,
                              @Nullable @Size(max = 200) String name,
                              @NotNull Criticality criticality,
                              @NotNull Lifecycle lifecycle,
                              @NotNull @PositiveOrZero Long version) {
    }

    private final AssetService service;

    AssetController(AssetService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Registered machines, optionally of one facility")
    List<Asset> list(@RequestParam(name = "facility_id", required = false) @Nullable String facilityId,
                     @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
                     @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return service.list(facilityId, limit, offset);
    }

    @GetMapping("/{machineId}")
    Asset get(@PathVariable String machineId) {
        return service.get(machineId);
    }

    @PutMapping("/{machineId}")
    @PreAuthorize("hasRole('" + Roles.ASSET_ADMIN + "')")
    @Operation(summary = "Confirm or change a machine's master data (asset administrators only)")
    Asset update(@PathVariable String machineId, @Valid @RequestBody UpdateAssetRequest request,
                 Principal principal) {
        return service.describe(machineId,
                new Asset.Description(request.facilityId(), request.name(), request.criticality(),
                        request.lifecycle()),
                request.version(), principal.getName());
    }
}
