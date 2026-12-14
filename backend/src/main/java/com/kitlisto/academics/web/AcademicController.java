package com.kitlisto.academics.web;

import com.kitlisto.academics.AcademicStructureService;
import com.kitlisto.academics.AcademicYear;
import com.kitlisto.academics.EducationLevel;
import com.kitlisto.academics.Grade;
import com.kitlisto.shared.SafeText;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Ciclos lectivos y salas/grados de la institucion autenticada. El tenant nunca viene en la solicitud. */
@RestController
@RequestMapping("/api/v1/institutions/me")
@Tag(name = "Estructura académica", description = "Ciclos lectivos y salas/grados de la institución")
public class AcademicController {

    private final AcademicStructureService service;

    public AcademicController(AcademicStructureService service) {
        this.service = service;
    }

    public record AcademicYearResponse(UUID id, int year, Instant createdAt) {
        static AcademicYearResponse from(AcademicYear y) {
            return new AcademicYearResponse(y.id(), y.year(), y.createdAt());
        }
    }

    public record GradeResponse(UUID id, EducationLevel level, String name, int sortOrder) {
        static GradeResponse from(Grade g) {
            return new GradeResponse(g.id(), g.level(), g.name(), g.sortOrder());
        }
    }

    public record CreateAcademicYearRequest(@NotNull @Min(2000) @Max(2100) Integer year) {
    }

    public record CreateGradeRequest(
            @NotNull EducationLevel level,
            @NotBlank @Size(max = 60) @SafeText String name,
            @Min(0) @Max(999) Integer sortOrder) {

        @Override
        public String toString() {
            return "CreateGradeRequest[***]";
        }
    }

    public record UpdateGradeRequest(
            @Size(min = 1, max = 60) @SafeText String name,
            @Min(0) @Max(999) Integer sortOrder) {

        @JsonIgnore
        @Schema(hidden = true)
        @AssertTrue
        public boolean isAnyFieldPresent() {
            return (name != null && !name.isBlank()) || sortOrder != null;
        }

        @Override
        public String toString() {
            return "UpdateGradeRequest[***]";
        }
    }

    @GetMapping("/academic-years")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Ciclos lectivos de la institución (más reciente primero)")
    public List<AcademicYearResponse> listYears() {
        return service.listYears().stream().map(AcademicYearResponse::from).toList();
    }

    @PostMapping(path = "/academic-years", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Crea un ciclo lectivo")
    public ResponseEntity<AcademicYearResponse> createYear(@Valid @RequestBody CreateAcademicYearRequest body) {
        return ResponseEntity.status(201).body(AcademicYearResponse.from(service.createYear(body.year())));
    }

    @GetMapping("/grades")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Salas y grados de la institución (por nivel y orden)")
    public List<GradeResponse> listGrades() {
        return service.listGrades().stream().map(GradeResponse::from).toList();
    }

    @PostMapping(path = "/grades", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Crea una sala o grado")
    public ResponseEntity<GradeResponse> createGrade(@Valid @RequestBody CreateGradeRequest body) {
        Grade created = service.createGrade(body.level(), body.name(), body.sortOrder() == null ? 0 : body.sortOrder());
        return ResponseEntity.status(201).body(GradeResponse.from(created));
    }

    @PatchMapping(path = "/grades/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Modifica nombre u orden de una sala o grado (el nivel no cambia)")
    public GradeResponse updateGrade(@PathVariable UUID id, @Valid @RequestBody UpdateGradeRequest body) {
        String name = body.name() == null || body.name().isBlank() ? null : body.name();
        return GradeResponse.from(service.updateGrade(id, name, body.sortOrder()));
    }
}
