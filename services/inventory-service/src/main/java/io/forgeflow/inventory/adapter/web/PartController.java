package io.forgeflow.inventory.adapter.web;

import io.forgeflow.inventory.application.PartService;
import io.forgeflow.inventory.domain.Part;
import io.forgeflow.inventory.domain.StockMovement;
import io.forgeflow.platform.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/parts")
@Tag(name = "Spare parts")
class PartController {

    private static final String STOREKEEPER = "hasRole('" + Roles.STOREKEEPER + "')";
    private static final long MAX_STOCK = 1_000_000;

    record CreatePartRequest(@NotBlank @Pattern(regexp = "^[A-Z0-9][A-Z0-9._-]{1,39}$") String partNumber,
                             @NotBlank @Size(max = 200) String name,
                             @NotBlank @Size(max = 20) String unit,
                             @Nullable @Size(max = 100) String location,
                             @NotNull @PositiveOrZero @Max(MAX_STOCK) Long reorderPoint,
                             @NotNull @PositiveOrZero @Max(MAX_STOCK) Long onHand) {
    }

    /** {@code version} is the version the client last read (optimistic concurrency). */
    record UpdatePartRequest(@NotBlank @Size(max = 200) String name,
                             @NotBlank @Size(max = 20) String unit,
                             @Nullable @Size(max = 100) String location,
                             @NotNull @PositiveOrZero @Max(MAX_STOCK) Long reorderPoint,
                             @NotNull @PositiveOrZero Long version) {
    }

    record ReceiptRequest(@NotNull @Positive @Max(100_000) Long quantity, @Nullable @Size(max = 500) String note) {
    }

    record AdjustmentRequest(@NotNull @PositiveOrZero @Max(MAX_STOCK) Long countedOnHand,
                             @NotBlank @Size(max = 500) String note) {
    }

    private final PartService service;

    PartController(PartService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "Parts, low stock first; q matches part number or name")
    List<Part> list(@RequestParam(required = false) @Nullable @Size(max = 100) String q,
                    @RequestParam(name = "low_stock", defaultValue = "false") boolean lowStock,
                    @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return service.search(q, lowStock, limit);
    }

    @GetMapping("/{partNumber}")
    Part get(@PathVariable String partNumber) {
        return service.get(partNumber);
    }

    @PostMapping
    @PreAuthorize(STOREKEEPER)
    @Operation(summary = "Add a part to the catalogue with its opening stock (storekeepers only)")
    ResponseEntity<Part> create(@Valid @RequestBody CreatePartRequest request, Principal principal) {
        Part part = service.create(request.partNumber(),
                new Part.Description(request.name().strip(), request.unit().strip(), blankToNull(request.location()),
                        request.reorderPoint()),
                request.onHand(), principal.getName());
        return ResponseEntity.created(URI.create("/api/v1/parts/" + part.partNumber())).body(part);
    }

    @PutMapping("/{partNumber}")
    @PreAuthorize(STOREKEEPER)
    @Operation(summary = "Change a part's description, location or reorder point (storekeepers only)")
    Part update(@PathVariable String partNumber, @Valid @RequestBody UpdatePartRequest request,
                Principal principal) {
        return service.describe(partNumber,
                new Part.Description(request.name().strip(), request.unit().strip(), blankToNull(request.location()),
                        request.reorderPoint()),
                request.version(), principal.getName());
    }

    @PostMapping("/{partNumber}/receipts")
    @PreAuthorize(STOREKEEPER)
    @Operation(summary = "Book incoming goods (storekeepers only)")
    Part receive(@PathVariable String partNumber, @Valid @RequestBody ReceiptRequest request, Principal principal) {
        return service.receive(partNumber, request.quantity(), blankToNull(request.note()), principal.getName());
    }

    @PostMapping("/{partNumber}/adjustments")
    @PreAuthorize(STOREKEEPER)
    @Operation(summary = "Correct stock after a count; the note says why (storekeepers only)")
    Part adjust(@PathVariable String partNumber, @Valid @RequestBody AdjustmentRequest request,
                Principal principal) {
        return service.adjust(partNumber, request.countedOnHand(), request.note().strip(), principal.getName());
    }

    @GetMapping("/{partNumber}/movements")
    @Operation(summary = "The part's stock ledger, newest first")
    List<StockMovement> movements(@PathVariable String partNumber,
                                  @RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
        return service.movements(partNumber, limit);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
