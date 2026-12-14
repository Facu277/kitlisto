package com.kitlisto.schoollists.web;

import com.kitlisto.schoollists.ItemCategory;
import com.kitlisto.schoollists.SchoolListModels;
import com.kitlisto.schoollists.SchoolListModels.ListVersion;
import com.kitlisto.schoollists.SchoolListModels.NewItem;
import com.kitlisto.schoollists.SchoolListModels.SchoolListDetail;
import com.kitlisto.schoollists.SchoolListModels.SchoolListSummary;
import com.kitlisto.schoollists.SchoolListService;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.SafeText;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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

import java.util.List;
import java.util.UUID;

/**
 * Listas escolares de la institucion autenticada: crear, editar el borrador, publicar, crear nueva version y
 * archivar. El tenant nunca viene en la solicitud. No incluir datos de alumnos en descripciones ni notas.
 */
@RestController
@RequestMapping("/api/v1/institutions/me/lists")
@Tag(name = "Listas escolares (institución)", description = "Edición, versionado y publicación de listas")
public class InstitutionSchoolListController {

    private final SchoolListService service;

    public InstitutionSchoolListController(SchoolListService service) {
        this.service = service;
    }

    public record CreateSchoolListRequest(
            @NotNull UUID academicYearId,
            @NotNull UUID gradeId,
            @Size(max = 40) @SafeText String division) {

        @Override
        public String toString() {
            return "CreateSchoolListRequest[***]";
        }
    }

    public record ItemRequest(
            @NotNull ItemCategory category,
            @NotBlank @Size(max = 300) @SafeText String description,
            @NotNull @Min(1) @Max(999) Integer quantity,
            @NotNull Boolean mandatory,
            @Size(max = 500) @SafeText(allowLineBreaks = true) String notes) {

        @Override
        public String toString() {
            return "ItemRequest[***]";
        }
    }

    public record ReplaceItemsRequest(
            @NotNull @Min(0) Integer revision,
            @NotNull @Size(max = SchoolListModels.MAX_ITEMS) List<@Valid @NotNull ItemRequest> items) {

        @Override
        public String toString() {
            return "ReplaceItemsRequest[revision=" + revision + "]";
        }
    }

    public record PublishRequest(@NotNull @Min(0) Integer revision) {
    }

    @GetMapping
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Listas de la institución (por defecto sin las archivadas)")
    public PageResult<SchoolListSummary> list(
            @RequestParam(defaultValue = "false") boolean includeArchived,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(includeArchived, page, size);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Crea una lista (ciclo + sala/grado + división opcional) con un borrador vacío")
    public ResponseEntity<SchoolListDetail> create(@Valid @RequestBody CreateSchoolListRequest body) {
        SchoolListDetail created = service.create(body.academicYearId(), body.gradeId(), body.division());
        return ResponseEntity.status(201)
                .header(HttpHeaders.LOCATION, "/api/v1/institutions/me/lists/" + created.list().id())
                .body(created);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Detalle: borrador, versión vigente e historial de versiones")
    public SchoolListDetail get(@PathVariable UUID id) {
        return service.get(id);
    }

    @GetMapping("/{id}/versions/{number}")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Una versión concreta con sus artículos")
    public ListVersion version(@PathVariable UUID id, @PathVariable @Min(1) int number) {
        return service.getVersion(id, number);
    }

    @PutMapping(path = "/{id}/draft/items", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Reemplaza los artículos del borrador (exige la revisión actual)")
    public ListVersion replaceItems(@PathVariable UUID id, @Valid @RequestBody ReplaceItemsRequest body) {
        List<NewItem> items = body.items().stream()
                .map(i -> new NewItem(i.category(), i.description(), i.quantity(), i.mandatory(), i.notes()))
                .toList();
        return service.replaceDraftItems(id, body.revision(), items);
    }

    @PostMapping(path = "/{id}/publish", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Publica el borrador (institución verificada; la versión anterior queda reemplazada)")
    public SchoolListDetail publish(@PathVariable UUID id, @Valid @RequestBody PublishRequest body) {
        return service.publish(id, body.revision());
    }

    @PostMapping("/{id}/new-version")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Crea un borrador nuevo a partir de la versión vigente")
    public SchoolListDetail newVersion(@PathVariable UUID id) {
        return service.newVersion(id);
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    @Operation(summary = "Archiva la lista (idempotente; deja de verse para las librerías)")
    public ResponseEntity<Void> archive(@PathVariable UUID id) {
        service.archive(id);
        return ResponseEntity.noContent().build();
    }
}
