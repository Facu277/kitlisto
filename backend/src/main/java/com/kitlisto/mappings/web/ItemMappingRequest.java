package com.kitlisto.mappings.web;

import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Equivalencias de un articulo: producto principal (null = sin producto) y sustitutos en orden. Ambos vacios borran
 * las equivalencias del articulo. Una propiedad desconocida (tenantId...) se rechaza con 400.
 */
public record ItemMappingRequest(UUID primaryProductId, @Size(max = 5) List<UUID> substituteProductIds) {
}
