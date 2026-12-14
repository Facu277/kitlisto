package com.kitlisto.mappings.web;

import com.kitlisto.mappings.MappingService;
import com.kitlisto.mappings.web.MappingResponses.ItemMappingResponse;
import com.kitlisto.mappings.web.MappingResponses.VersionMappingResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Equivalencias de la libreria para una version publicada de lista escolar. Lectura: OWNER y STAFF. Escritura: solo
 * OWNER y solo sobre la version vigente.
 */
@RestController
@RequestMapping("/api/v1/bookstore/mappings/{versionId}")
@Tag(name = "Equivalencias", description = "Productos del catálogo para cada artículo de una lista publicada")
public class MappingController {

    private final MappingService mappings;

    public MappingController(MappingService mappings) {
        this.mappings = mappings;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Artículos de la versión con su producto principal, sustitutos y cobertura")
    public VersionMappingResponse get(@PathVariable UUID versionId) {
        return VersionMappingResponse.from(mappings.get(versionId));
    }

    @PutMapping(path = "/items/{position}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Reemplaza el producto principal y los sustitutos de un artículo (solo propietario)")
    public ItemMappingResponse replace(@PathVariable UUID versionId, @PathVariable @Min(1) @Max(500) int position,
                               @Valid @RequestBody ItemMappingRequest body) {
        return ItemMappingResponse.from(
                mappings.replace(versionId, position, body.primaryProductId(), body.substituteProductIds()));
    }
}
