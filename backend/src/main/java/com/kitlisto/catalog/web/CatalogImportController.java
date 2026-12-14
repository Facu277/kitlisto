package com.kitlisto.catalog.web;

import com.kitlisto.catalog.importing.ImportReport;
import com.kitlisto.catalog.product.ProductImportService;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;

/**
 * Importacion CSV del catalogo (solo propietario). El cuerpo es el archivo en texto ({@code text/csv}, UTF-8),
 * de hasta {@link #MAX_BYTES} bytes. {@code /preview} no escribe nada; {@code POST} aplica todo o nada y, si hay
 * errores, responde 422 con el mismo reporte que la vista previa. El contenido del archivo nunca se registra.
 */
@RestController
@RequestMapping("/api/v1/bookstore/catalog/imports")
@Tag(name = "Catálogo", description = "Productos de la librería")
public class CatalogImportController {

    public static final int MAX_BYTES = 1024 * 1024;
    private static final String CSV = "text/csv";

    private final ProductImportService imports;

    public CatalogImportController(ProductImportService imports) {
        this.imports = imports;
    }

    @PostMapping(path = "/preview", consumes = CSV)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Analiza un CSV del catálogo sin guardar: altas, actualizaciones y errores por fila")
    public ResponseEntity<?> preview(HttpServletRequest request) throws IOException {
        byte[] csv = readLimited(request);
        if (csv == null) {
            return tooLarge();
        }
        return ResponseEntity.ok(imports.preview(csv));
    }

    @PostMapping(consumes = CSV)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Importa un CSV del catálogo (alta o actualización por SKU; todo o nada)")
    public ResponseEntity<?> apply(HttpServletRequest request) throws IOException {
        byte[] csv = readLimited(request);
        if (csv == null) {
            return tooLarge();
        }
        ImportReport report = imports.apply(csv);
        if (!report.applied()) {
            ProblemDetail problem = ProblemResponses.problem(HttpStatus.valueOf(422), ErrorCodes.IMPORT_INVALID,
                    "Importación rechazada", "El archivo tiene errores: no se guardó ningún cambio.");
            problem.setProperty("report", report);
            return ResponseEntity.status(422).body(problem);
        }
        return ResponseEntity.ok(report);
    }

    /** Lee como maximo MAX_BYTES; null si el cuerpo es mas grande (sin leerlo entero). */
    private static byte[] readLimited(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BYTES) {
            return null;
        }
        try (InputStream in = request.getInputStream()) {
            byte[] body = in.readNBytes(MAX_BYTES + 1);
            return body.length > MAX_BYTES ? null : body;
        }
    }

    private static ResponseEntity<ProblemDetail> tooLarge() {
        return ResponseEntity.status(413).body(ProblemResponses.problem(HttpStatus.valueOf(413),
                ErrorCodes.IMPORT_TOO_LARGE, "Archivo demasiado grande", "El archivo supera el máximo de 1 MiB."));
    }
}
