import { ApiError, apiPostFile } from "./api";

/** Contrato de catalog.importing.ImportReport. */
export interface ImportRowResult {
  line: number;
  sku: string;
  action: "CREATE" | "UPDATE" | "UNCHANGED";
  changedFields: string[];
}

export interface ImportRowError {
  /** null: error de todo el archivo (codificación, encabezado...). */
  line: number | null;
  column: string | null;
  code: string;
  message: string;
}

export interface ImportReport {
  totalRows: number;
  toCreate: number;
  toUpdate: number;
  unchanged: number;
  applied: boolean;
  rows: ImportRowResult[];
  /** Hasta 200 errores; `errorCount` es el total. */
  errors: ImportRowError[];
  errorCount: number;
}

/** Límites del backend (CatalogImportController.MAX_BYTES y ProductImportService.MAX_ROWS). */
export const IMPORT_LIMITS = { maxBytes: 1024 * 1024, maxRows: 2000 } as const;

const IMPORTS = "/bookstore/catalog/imports";
const CSV = "text/csv; charset=utf-8";

/** Analiza el archivo sin guardar nada. */
export function previewImport(file: Blob | ArrayBuffer): Promise<ImportReport> {
  return apiPostFile<ImportReport>(`${IMPORTS}/preview`, CSV, file);
}

/** Aplica la importación (todo o nada). Si hay errores lanza ApiError 422; usar {@link reportFromError}. */
export function applyImport(file: Blob | ArrayBuffer): Promise<ImportReport> {
  return apiPostFile<ImportReport>(IMPORTS, CSV, file);
}

/** Reporte incluido en un rechazo 422 (IMPORT_INVALID), o null. */
export function reportFromError(error: unknown): ImportReport | null {
  if (error instanceof ApiError && error.status === 422 && error.problem) {
    const report = error.problem.report;
    if (report && typeof report === "object" && Array.isArray((report as ImportReport).errors)) {
      return report as ImportReport;
    }
  }
  return null;
}

/**
 * Plantilla con datos ficticios. Lleva BOM y punto y coma para que Excel en español la abra en columnas y con
 * tildes; el backend también acepta coma como separador.
 */
export const IMPORT_TEMPLATE =
  "﻿sku;nombre;descripcion;categoria;marca;precio\r\n" +
  "CUA-001;Cuaderno tapa dura 48 hojas;Rayado;Cuadernos;Marca Ficticia;2500,00\r\n" +
  "LAP-HB;Lápiz negro HB;;Escritura;;350\r\n";

export const FIELD_LABELS: Record<string, string> = {
  name: "nombre",
  description: "descripción",
  category: "categoría",
  brand: "marca",
  price: "precio",
};
