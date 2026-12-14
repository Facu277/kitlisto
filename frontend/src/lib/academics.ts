import { apiRequest } from "./api";

/** Nivel educativo (academics.EducationLevel). */
export type EducationLevel = "INICIAL" | "PRIMARIO";

export const LEVEL_LABELS: Record<EducationLevel, string> = {
  INICIAL: "Inicial",
  PRIMARIO: "Primario",
};

/** Contrato de AcademicController.AcademicYearResponse. */
export interface AcademicYear {
  id: string;
  year: number;
  createdAt: string;
}

/** Contrato de AcademicController.GradeResponse. */
export interface Grade {
  id: string;
  level: EducationLevel;
  name: string;
  sortOrder: number;
}

export const YEAR_MIN = 2000;
export const YEAR_MAX = 2100;
export const GRADE_NAME_MAX = 60;
export const SORT_ORDER_MAX = 999;

const BASE = "/institutions/me";

export function listYears(): Promise<AcademicYear[]> {
  return apiRequest<AcademicYear[]>("GET", `${BASE}/academic-years`);
}

export function createYear(year: number): Promise<AcademicYear> {
  return apiRequest<AcademicYear>("POST", `${BASE}/academic-years`, { year });
}

export function listGrades(): Promise<Grade[]> {
  return apiRequest<Grade[]>("GET", `${BASE}/grades`);
}

export function createGrade(level: EducationLevel, name: string, sortOrder: number): Promise<Grade> {
  return apiRequest<Grade>("POST", `${BASE}/grades`, { level, name, sortOrder });
}

export function updateGrade(id: string, changes: { name?: string; sortOrder?: number }): Promise<Grade> {
  return apiRequest<Grade>("PATCH", `${BASE}/grades/${encodeURIComponent(id)}`, changes);
}

/** "Sala de 4 (Inicial)". */
export function gradeLabel(grade: { level: EducationLevel; name: string }): string {
  return `${grade.name} (${LEVEL_LABELS[grade.level] ?? grade.level})`;
}
