package com.kitlisto.catalog.importing;

import java.util.List;

/**
 * Resultado de analizar (vista previa) o aplicar una importacion CSV del catalogo.
 *
 * <p>{@code rows} lista las filas validas con su accion; {@code errors} lista hasta {@link #MAX_LISTED_ERRORS}
 * errores ({@code errorCount} es el total). Un error de archivo (encabezado, codificacion, formato) tiene
 * {@code line} y {@code column} nulos o solo la linea. Los mensajes son constantes: nunca repiten el contenido de
 * las celdas. {@code applied} es true solo si la importacion se guardo.
 */
public record ImportReport(int totalRows, int toCreate, int toUpdate, int unchanged, boolean applied,
                           List<RowResult> rows, List<RowError> errors, int errorCount) {

    public static final int MAX_LISTED_ERRORS = 200;

    public enum Action { CREATE, UPDATE, UNCHANGED }

    /** Fila valida: SKU (dato propio de la libreria, ya validado), accion y nombres de los campos que cambian. */
    public record RowResult(int line, String sku, Action action, List<String> changedFields) {
    }

    public record RowError(Integer line, String column, String code, String message) {
    }

    public boolean hasErrors() {
        return errorCount > 0;
    }

    /** Reporte de un error que invalida todo el archivo. */
    public static ImportReport fileError(Integer line, String code, String message) {
        return new ImportReport(0, 0, 0, 0, false, List.of(), List.of(new RowError(line, null, code, message)), 1);
    }
}
