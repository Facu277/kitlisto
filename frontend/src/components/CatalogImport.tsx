"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useRef, useState, type ChangeEvent } from "react";
import { ApiError } from "@/lib/api";
import {
  applyImport,
  FIELD_LABELS,
  IMPORT_LIMITS,
  IMPORT_TEMPLATE,
  previewImport,
  reportFromError,
  type ImportReport,
} from "@/lib/catalogImport";
import { errorMessage } from "@/lib/errors";

const ACTION_LABELS = {
  CREATE: "Nuevo",
  UPDATE: "Actualiza",
  UNCHANGED: "Sin cambios",
} as const;
/** Filas válidas que se muestran en detalle (el resumen cuenta todas). */
const MAX_LISTED_ROWS = 100;

const BUTTON = "rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100 disabled:opacity-50";
const PRIMARY = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50";

type Notice = { tone: "error" | "success"; text: string } | null;

function downloadTemplate() {
  const url = URL.createObjectURL(new Blob([IMPORT_TEMPLATE], { type: "text/csv;charset=utf-8" }));
  const link = document.createElement("a");
  link.href = url;
  link.download = "plantilla-catalogo.csv";
  link.click();
  URL.revokeObjectURL(url);
}

function importErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    if (error.code === "IMPORT_TOO_LARGE") return "El archivo supera el máximo de 1 MiB.";
    if (error.code === "SKU_DUPLICATE") {
      return "Otro cambio creó un producto con un SKU del archivo mientras importabas. Volvé a previsualizar.";
    }
  }
  return errorMessage(error, fallback);
}

/**
 * Importación CSV del catálogo (solo propietario): elegir archivo → vista previa (sin guardar) → confirmar.
 * La confirmación se habilita solo si la vista previa no tiene errores; el backend vuelve a validar todo y aplica
 * todo o nada. Se envían los bytes del archivo tal cual: el backend exige UTF-8 y lo informa si no lo es.
 */
export function CatalogImport() {
  const router = useRouter();
  const inputRef = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<{
    name: string;
    content: ArrayBuffer;
  } | null>(null);
  const [report, setReport] = useState<ImportReport | null>(null);
  const [busy, setBusy] = useState<"preview" | "apply" | null>(null);
  const [notice, setNotice] = useState<Notice>(null);

  function handleAuth(error: unknown): boolean {
    if (error instanceof ApiError && error.status === 401) {
      router.replace("/login");
      return true;
    }
    return false;
  }

  async function onFileChange(event: ChangeEvent<HTMLInputElement>) {
    setReport(null);
    setNotice(null);
    setFile(null);
    const selected = event.target.files?.[0];
    if (!selected) return;
    if (selected.size > IMPORT_LIMITS.maxBytes) {
      setNotice({
        tone: "error",
        text: "El archivo supera el máximo de 1 MiB.",
      });
      return;
    }
    if (selected.size === 0) {
      setNotice({ tone: "error", text: "El archivo está vacío." });
      return;
    }
    setFile({ name: selected.name, content: await selected.arrayBuffer() });
  }

  async function onPreview() {
    if (!file) return;
    setBusy("preview");
    setNotice(null);
    try {
      setReport(await previewImport(file.content));
    } catch (error) {
      if (!handleAuth(error)) {
        setNotice({
          tone: "error",
          text: importErrorMessage(error, "No pudimos analizar el archivo. Intentá de nuevo."),
        });
      }
    } finally {
      setBusy(null);
    }
  }

  async function onApply() {
    if (!file || !report) return;
    setBusy("apply");
    setNotice(null);
    try {
      const result = await applyImport(file.content);
      setNotice({
        tone: "success",
        text: `Importación completada: ${result.toCreate} productos nuevos, ${result.toUpdate} actualizados y ${result.unchanged} sin cambios.`,
      });
      setReport(null);
      setFile(null);
      if (inputRef.current) inputRef.current.value = "";
    } catch (error) {
      if (handleAuth(error)) return;
      const rejected = reportFromError(error);
      if (rejected) {
        setReport(rejected);
        setNotice({
          tone: "error",
          text: "El catálogo cambió desde la vista previa y el archivo ahora tiene errores: no se guardó nada.",
        });
      } else {
        setNotice({
          tone: "error",
          text: importErrorMessage(error, "No pudimos importar el archivo. Intentá de nuevo."),
        });
      }
    } finally {
      setBusy(null);
    }
  }

  const canApply = Boolean(report && report.errorCount === 0 && report.toCreate + report.toUpdate > 0);

  return (
    <div className="space-y-6">
      <section aria-labelledby="formato" className="rounded-lg border border-slate-200 bg-white p-4 text-sm">
        <h2 id="formato" className="mb-2 text-lg font-semibold">
          Formato del archivo
        </h2>
        <ul className="mb-3 list-disc space-y-1 pl-5 text-slate-700">
          <li>
            CSV en UTF-8 (en Excel: «Guardar como» → «CSV UTF-8»), separado por coma o punto y coma, de hasta 1 MiB y{" "}
            {IMPORT_LIMITS.maxRows} productos.
          </li>
          <li>
            Columnas: <code>sku</code>, <code>nombre</code> y <code>precio</code> obligatorias; <code>descripcion</code>
            , <code>categoria</code> y <code>marca</code> opcionales.
          </li>
          <li>Si el SKU ya existe en tu catálogo, el producto se actualiza; si no, se crea.</li>
          <li>
            Las celdas opcionales vacías no borran lo que ya tiene un producto. Sin categoría, uno nuevo queda en
            «Otros».
          </li>
          <li>Precio con coma o punto decimal y sin separador de miles (por ejemplo 2500,50).</li>
          <li>Si alguna fila tiene errores no se guarda nada.</li>
        </ul>
        <button type="button" onClick={downloadTemplate} className={BUTTON}>
          Descargar plantilla
        </button>
      </section>

      <section aria-labelledby="archivo" className="space-y-3">
        <h2 id="archivo" className="text-lg font-semibold">
          Archivo
        </h2>
        <div className="flex flex-wrap items-end gap-3">
          <label className="flex flex-col text-sm">
            Archivo CSV
            <input
              ref={inputRef}
              type="file"
              accept=".csv,text/csv"
              onChange={(e) => void onFileChange(e)}
              className="mt-1 text-sm"
            />
          </label>
          <button type="button" onClick={() => void onPreview()} disabled={!file || busy !== null} className={BUTTON}>
            {busy === "preview" ? "Analizando…" : "Previsualizar"}
          </button>
          <button
            type="button"
            onClick={() => void onApply()}
            disabled={!canApply || busy !== null}
            className={PRIMARY}
          >
            {busy === "apply" ? "Importando…" : "Confirmar importación"}
          </button>
        </div>
      </section>

      {notice && (
        <p
          role={notice.tone === "error" ? "alert" : "status"}
          className={notice.tone === "error" ? "text-red-700" : "text-emerald-800"}
        >
          {notice.text}
        </p>
      )}

      {report && <ImportPreview report={report} />}

      <p>
        <Link href="/catalog" className="text-sky-800 underline">
          Volver al catálogo
        </Link>
      </p>
    </div>
  );
}

function ImportPreview({ report }: { report: ImportReport }) {
  const listed = report.rows.filter((r) => r.action !== "UNCHANGED").slice(0, MAX_LISTED_ROWS);
  const changes = report.toCreate + report.toUpdate;
  return (
    <section aria-labelledby="vista-previa" className="space-y-4">
      <h2 id="vista-previa" className="text-lg font-semibold">
        Vista previa
      </h2>
      <p role="status">
        {report.totalRows} filas: {report.toCreate} productos nuevos, {report.toUpdate} actualizados y{" "}
        {report.unchanged} sin cambios.
        {report.errorCount > 0
          ? ` Hay ${report.errorCount} ${report.errorCount === 1 ? "error" : "errores"}: corregí el archivo y volvé a previsualizar.`
          : changes === 0
            ? " No hay cambios para importar."
            : " No hay errores: podés confirmar la importación."}
      </p>

      {report.errors.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-red-200 bg-white">
          <table className="min-w-full text-left text-sm">
            <caption className="sr-only">Errores del archivo</caption>
            <thead className="bg-red-50">
              <tr>
                <th scope="col" className="px-3 py-2">
                  Fila
                </th>
                <th scope="col" className="px-3 py-2">
                  Columna
                </th>
                <th scope="col" className="px-3 py-2">
                  Problema
                </th>
              </tr>
            </thead>
            <tbody>
              {report.errors.map((e, i) => (
                <tr key={`${e.line ?? "archivo"}-${e.column ?? ""}-${i}`} className="border-t border-slate-100">
                  <td className="px-3 py-2">{e.line ?? "Archivo"}</td>
                  <td className="px-3 py-2">{e.column ?? "—"}</td>
                  <td className="px-3 py-2">{e.message}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {report.errorCount > report.errors.length && (
            <p className="px-3 py-2 text-sm text-slate-600">
              Y {report.errorCount - report.errors.length} errores más.
            </p>
          )}
        </div>
      )}

      {report.errorCount === 0 && listed.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="min-w-full text-left text-sm">
            <caption className="sr-only">Cambios a importar</caption>
            <thead className="bg-slate-50">
              <tr>
                <th scope="col" className="px-3 py-2">
                  Fila
                </th>
                <th scope="col" className="px-3 py-2">
                  SKU
                </th>
                <th scope="col" className="px-3 py-2">
                  Acción
                </th>
                <th scope="col" className="px-3 py-2">
                  Cambios
                </th>
              </tr>
            </thead>
            <tbody>
              {listed.map((r) => (
                <tr key={r.line} className="border-t border-slate-100">
                  <td className="px-3 py-2">{r.line}</td>
                  <td className="px-3 py-2 font-mono">{r.sku}</td>
                  <td className="px-3 py-2">{ACTION_LABELS[r.action]}</td>
                  <td className="px-3 py-2">{r.changedFields.map((f) => FIELD_LABELS[f] ?? f).join(", ") || "—"}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {changes > listed.length && (
            <p className="px-3 py-2 text-sm text-slate-600">
              Se muestran las primeras {listed.length} filas con cambios.
            </p>
          )}
        </div>
      )}
    </section>
  );
}
