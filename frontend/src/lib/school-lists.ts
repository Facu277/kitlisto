import { ApiError, apiRequest } from "./api";
import type { EducationLevel } from "./academics";
import type { PageResult } from "./catalog";

/** Categoría fija de artículo (schoollists.ItemCategory). */
export type ItemCategory =
  | "CUADERNOS"
  | "PAPELERIA"
  | "ESCRITURA"
  | "ARTE"
  | "GEOMETRIA"
  | "LIBROS"
  | "HIGIENE"
  | "OTROS";

export const CATEGORY_LABELS: Record<ItemCategory, string> = {
  CUADERNOS: "Cuadernos",
  PAPELERIA: "Papelería",
  ESCRITURA: "Escritura",
  ARTE: "Arte",
  GEOMETRIA: "Geometría",
  LIBROS: "Libros",
  HIGIENE: "Higiene",
  OTROS: "Otros",
};

export const CATEGORIES = Object.keys(CATEGORY_LABELS) as ItemCategory[];

/** Límites del backend (SchoolListModels.MAX_ITEMS y validaciones de InstitutionSchoolListController). */
export const LIMITS = {
  maxItems: 200,
  descriptionMax: 300,
  notesMax: 500,
  divisionMax: 40,
  quantityMin: 1,
  quantityMax: 999,
} as const;

export type VersionStatus = "DRAFT" | "SUBMITTED" | "PUBLISHED" | "SUPERSEDED";

export const VERSION_STATUS_LABELS: Record<VersionStatus, string> = {
  DRAFT: "Borrador",
  SUBMITTED: "En revisión",
  PUBLISHED: "Vigente",
  SUPERSEDED: "Reemplazada",
};

export interface ListItem {
  position: number;
  category: ItemCategory;
  description: string;
  quantity: number;
  mandatory: boolean;
  notes: string | null;
}

export interface NewItem {
  category: ItemCategory;
  description: string;
  quantity: number;
  mandatory: boolean;
  notes: string | null;
}

export interface ListVersion {
  id: string;
  number: number;
  status: VersionStatus;
  revision: number;
  publishedAt: string | null;
  items: ListItem[];
}

export interface VersionInfo {
  id: string;
  number: number;
  status: VersionStatus;
  publishedAt: string | null;
}

export interface SchoolListSummary {
  id: string;
  academicYearId: string;
  year: number;
  gradeId: string;
  level: EducationLevel;
  gradeName: string;
  division: string | null;
  status: "ACTIVE" | "SUSPENDED" | "ARCHIVED";
  publishedVersion: number | null;
  draftVersion: number | null;
  updatedAt: string;
}

export interface SchoolListDetail {
  list: SchoolListSummary;
  draft: ListVersion | null;
  published: ListVersion | null;
  versions: VersionInfo[];
}

export interface PublishedListSummary {
  versionId: string;
  listId: string;
  institutionName: string;
  institutionSlug: string;
  year: number;
  level: EducationLevel;
  gradeName: string;
  division: string | null;
  versionNumber: number;
  publishedAt: string;
  itemCount: number;
}

export interface PublishedListDetail {
  list: PublishedListSummary;
  current: boolean;
  items: ListItem[];
}

export const PAGE_SIZE = 20;

const LISTS = "/institutions/me/lists";
const PUBLISHED = "/bookstore/school-lists";

function safePage(page: number): number {
  return Number.isInteger(page) && page >= 0 ? page : 0;
}

function id(value: string): string {
  return encodeURIComponent(value);
}

// ------------------------------------------------------------------ institución

export function listSchoolLists(page: number, includeArchived: boolean): Promise<PageResult<SchoolListSummary>> {
  return apiRequest("GET", `${LISTS}?includeArchived=${includeArchived}&page=${safePage(page)}&size=${PAGE_SIZE}`);
}

export function createSchoolList(academicYearId: string, gradeId: string, division: string | null): Promise<SchoolListDetail> {
  return apiRequest("POST", LISTS, { academicYearId, gradeId, division });
}

export function getSchoolList(listId: string): Promise<SchoolListDetail> {
  return apiRequest("GET", `${LISTS}/${id(listId)}`);
}

export function getVersion(listId: string, number: number): Promise<ListVersion> {
  return apiRequest("GET", `${LISTS}/${id(listId)}/versions/${number}`);
}

export function saveDraftItems(listId: string, revision: number, items: NewItem[]): Promise<ListVersion> {
  return apiRequest("PUT", `${LISTS}/${id(listId)}/draft/items`, { revision, items });
}

export function publishList(listId: string, revision: number): Promise<SchoolListDetail> {
  return apiRequest("POST", `${LISTS}/${id(listId)}/publish`, { revision });
}

export function createNewVersion(listId: string): Promise<SchoolListDetail> {
  return apiRequest("POST", `${LISTS}/${id(listId)}/new-version`);
}

export function archiveList(listId: string): Promise<void> {
  return apiRequest("POST", `${LISTS}/${id(listId)}/archive`);
}

// ------------------------------------------------------------------ librería

export interface PublishedFilters {
  year?: number;
  institution?: string;
}

export function listPublished(page: number, filters: PublishedFilters): Promise<PageResult<PublishedListSummary>> {
  const params = new URLSearchParams();
  if (filters.year !== undefined) params.set("year", String(filters.year));
  if (filters.institution) params.set("institution", filters.institution);
  params.set("page", String(safePage(page)));
  params.set("size", String(PAGE_SIZE));
  return apiRequest("GET", `${PUBLISHED}?${params.toString()}`);
}

export function getPublished(versionId: string): Promise<PublishedListDetail> {
  return apiRequest("GET", `${PUBLISHED}/${id(versionId)}`);
}

// ------------------------------------------------------------------ presentación

/** "1.er grado · División A · 2027". */
export function listTitle(list: { gradeName: string; division: string | null; year: number }): string {
  return [list.gradeName, list.division ? `División ${list.division}` : null, String(list.year)]
    .filter(Boolean)
    .join(" · ");
}

export function formatDate(iso: string | null): string {
  if (!iso) return "";
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? ""
    : date.toLocaleDateString("es-AR", { day: "2-digit", month: "2-digit", year: "numeric" });
}

const ERROR_MESSAGES: Record<string, string> = {
  REVISION_CONFLICT: "La lista cambió desde que la abriste (quizás en otra pestaña). Recargala para ver la versión actual.",
  INSTITUTION_NOT_VERIFIED: "La institución todavía no está verificada: podés preparar listas, pero no publicarlas.",
  DRAFT_EMPTY: "Agregá al menos un artículo antes de publicar.",
  DRAFT_EXISTS: "La lista ya tiene un borrador en edición.",
  DRAFT_NOT_FOUND: "La lista no tiene un borrador en edición.",
  NOTHING_PUBLISHED: "La lista todavía no tiene una versión publicada.",
  LIST_NOT_ACTIVE: "La lista está archivada y no se puede modificar.",
  LIST_DUPLICATE: "Ya existe una lista para ese ciclo, sala o grado y división.",
  ACADEMIC_YEAR_DUPLICATE: "Ese ciclo lectivo ya existe.",
  GRADE_DUPLICATE: "Ya existe una sala o grado con ese nombre en ese nivel.",
};

/** Mensaje para el usuario según el código estable del backend; nunca muestra detalles técnicos. */
export function errorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    if (error.code && ERROR_MESSAGES[error.code]) return ERROR_MESSAGES[error.code]!;
    if (error.status === 403) return "No tenés permiso para esta acción.";
    if (error.status === 404) return "No encontramos lo que buscabas.";
    if (error.status === 400) return "Revisá los datos ingresados.";
    if (error.status === 429) return "Demasiados intentos. Esperá un momento.";
  }
  return fallback;
}
