import { LIMITS, type ItemCategory, type ListItem, type NewItem } from "./school-lists";

/** Fila editable del borrador. `key` es local (estable entre renders); la posición la da el orden. */
export interface EditableItem {
  key: string;
  category: ItemCategory;
  description: string;
  quantity: string;
  mandatory: boolean;
  notes: string;
}

let counter = 0;

function nextKey(): string {
  counter += 1;
  return `item-${counter}`;
}

export function toEditable(items: ListItem[]): EditableItem[] {
  return items.map((item) => ({
    key: nextKey(),
    category: item.category,
    description: item.description,
    quantity: String(item.quantity),
    mandatory: item.mandatory,
    notes: item.notes ?? "",
  }));
}

export function emptyItem(): EditableItem {
  return { key: nextKey(), category: "OTROS", description: "", quantity: "1", mandatory: true, notes: "" };
}

/** Mueve la fila `index` una posición (delta -1 arriba, +1 abajo). Devuelve una lista nueva. */
export function moveItem(rows: EditableItem[], index: number, delta: -1 | 1): EditableItem[] {
  const target = index + delta;
  if (index < 0 || index >= rows.length || target < 0 || target >= rows.length) return rows;
  const copy = rows.slice();
  const [row] = copy.splice(index, 1);
  copy.splice(target, 0, row!);
  return copy;
}

// Mismas reglas que @SafeText del backend: sin caracteres de control (en notas se admiten tab y saltos de línea).
const CONTROL = /[\u0000-\u001f]/;
const CONTROL_EXCEPT_BREAKS = /[\u0000-\u0008\u000b\u000c\u000e-\u001f]/;

export type ValidationResult = { ok: true; items: NewItem[] } | { ok: false; errors: Record<string, string>; general?: string };

/** Valida las filas con los límites del backend y las convierte al cuerpo de la API. */
export function validateItems(rows: EditableItem[]): ValidationResult {
  if (rows.length > LIMITS.maxItems) {
    return { ok: false, errors: {}, general: `Una lista admite hasta ${LIMITS.maxItems} artículos.` };
  }
  const errors: Record<string, string> = {};
  const items: NewItem[] = [];
  for (const row of rows) {
    const description = row.description.trim();
    const notes = row.notes.trim();
    const quantity = /^\d+$/.test(row.quantity.trim()) ? Number(row.quantity.trim()) : NaN;
    if (!description) {
      errors[row.key] = "Escribí una descripción.";
    } else if (description.length > LIMITS.descriptionMax) {
      errors[row.key] = `La descripción admite hasta ${LIMITS.descriptionMax} caracteres.`;
    } else if (CONTROL.test(description) || CONTROL_EXCEPT_BREAKS.test(notes)) {
      errors[row.key] = "El texto tiene caracteres no permitidos.";
    } else if (!(quantity >= LIMITS.quantityMin && quantity <= LIMITS.quantityMax)) {
      errors[row.key] = `La cantidad debe ser un número entre ${LIMITS.quantityMin} y ${LIMITS.quantityMax}.`;
    } else if (notes.length > LIMITS.notesMax) {
      errors[row.key] = `Las notas admiten hasta ${LIMITS.notesMax} caracteres.`;
    }
    items.push({ category: row.category, description, quantity, mandatory: row.mandatory, notes: notes || null });
  }
  return Object.keys(errors).length > 0 ? { ok: false, errors } : { ok: true, items };
}
