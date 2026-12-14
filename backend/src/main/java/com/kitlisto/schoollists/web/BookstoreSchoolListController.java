package com.kitlisto.schoollists.web;

import com.kitlisto.schoollists.PublishedListService;
import com.kitlisto.schoollists.SchoolListModels.PublishedListDetail;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.shared.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Listas publicadas (versiones vigentes de instituciones verificadas), de solo lectura para las librerías. */
@RestController
@RequestMapping("/api/v1/bookstore/school-lists")
@Tag(name = "Listas escolares (librería)", description = "Listas publicadas disponibles para armar ofertas")
public class BookstoreSchoolListController {

    private final PublishedListService service;

    public BookstoreSchoolListController(PublishedListService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Versiones vigentes, filtrables por ciclo lectivo e institución (slug)")
    public PageResult<PublishedListSummary> list(
            @RequestParam(required = false) @Min(2000) @Max(2100) Integer year,
            @RequestParam(required = false) @Pattern(regexp = "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$") String institution,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(year, institution, page, size);
    }

    @GetMapping("/{versionId}")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Detalle de una versión publicada con sus artículos")
    public PublishedListDetail get(@PathVariable UUID versionId) {
        return service.get(versionId);
    }
}
