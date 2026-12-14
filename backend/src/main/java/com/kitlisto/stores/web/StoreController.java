package com.kitlisto.stores.web;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.kitlisto.shared.SafeText;
import com.kitlisto.stores.Province;
import com.kitlisto.stores.Store;
import com.kitlisto.stores.StoreService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Sucursales de la libreria autenticada. El tenant nunca viene en la solicitud. */
@RestController
@RequestMapping("/api/v1/bookstore/stores")
@Tag(name = "Sucursales", description = "Sucursales y puntos de retiro de la librería")
public class StoreController {

    private final StoreService stores;

    public StoreController(StoreService stores) {
        this.stores = stores;
    }

    public record StoreResponse(UUID id, String name, String addressLine, String city, Province province,
                                String pickupNotes, String status, Instant createdAt, Instant updatedAt) {

        static StoreResponse from(Store s) {
            return new StoreResponse(s.id(), s.name(), s.addressLine(), s.city(), s.province(), s.pickupNotes(),
                    s.status(), s.createdAt(), s.updatedAt());
        }
    }

    public record CreateStoreRequest(
            @NotBlank @Size(max = 100) @SafeText String name,
            @NotBlank @Size(max = 200) @SafeText String addressLine,
            @NotBlank @Size(max = 100) @SafeText String city,
            @NotNull Province province,
            @Size(max = 500) @SafeText(allowLineBreaks = true) String pickupNotes) {

        @Override
        public String toString() {
            return "CreateStoreRequest[***]";
        }
    }

    /** Cambio parcial: los campos ausentes no se modifican; notas vacías ("") se borran. */
    public record UpdateStoreRequest(
            @Size(max = 100) @SafeText String name,
            @Size(max = 200) @SafeText String addressLine,
            @Size(max = 100) @SafeText String city,
            Province province,
            @Size(max = 500) @SafeText(allowLineBreaks = true) String pickupNotes) {

        @JsonIgnore
        @Schema(hidden = true)
        @AssertTrue
        public boolean isAnyFieldPresent() {
            return name != null || addressLine != null || city != null || province != null || pickupNotes != null;
        }

        @JsonIgnore
        @Schema(hidden = true)
        @AssertTrue
        public boolean isRequiredTextNotBlank() {
            return (name == null || !name.isBlank()) && (addressLine == null || !addressLine.isBlank())
                    && (city == null || !city.isBlank());
        }

        @Override
        public String toString() {
            return "UpdateStoreRequest[***]";
        }
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Sucursales de la librería (por defecto solo activas)")
    public List<StoreResponse> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return stores.list(includeArchived).stream().map(StoreResponse::from).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Detalle de una sucursal")
    public StoreResponse get(@PathVariable UUID id) {
        return StoreResponse.from(stores.get(id));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Crea una sucursal (solo propietario)")
    public ResponseEntity<StoreResponse> create(@Valid @RequestBody CreateStoreRequest body) {
        Store created = stores.create(new Store.Draft(body.name(), body.addressLine(), body.city(), body.province(),
                body.pickupNotes()));
        return ResponseEntity.status(201).header(HttpHeaders.LOCATION, "/api/v1/bookstore/stores/" + created.id())
                .body(StoreResponse.from(created));
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Modifica una sucursal (solo propietario)")
    public StoreResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateStoreRequest body) {
        return StoreResponse.from(stores.update(id, new Store.Changes(body.name(), body.addressLine(), body.city(),
                body.province(), body.pickupNotes())));
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Archiva la sucursal (idempotente; solo propietario)")
    public ResponseEntity<Void> archive(@PathVariable UUID id) {
        stores.archive(id);
        return ResponseEntity.noContent().build();
    }
}
