import { apiRequest } from "./api";

/** Jurisdicción argentina (stores.Province del backend). */
export type Province =
  | "BUENOS_AIRES"
  | "CABA"
  | "CATAMARCA"
  | "CHACO"
  | "CHUBUT"
  | "CORDOBA"
  | "CORRIENTES"
  | "ENTRE_RIOS"
  | "FORMOSA"
  | "JUJUY"
  | "LA_PAMPA"
  | "LA_RIOJA"
  | "MENDOZA"
  | "MISIONES"
  | "NEUQUEN"
  | "RIO_NEGRO"
  | "SALTA"
  | "SAN_JUAN"
  | "SAN_LUIS"
  | "SANTA_CRUZ"
  | "SANTA_FE"
  | "SANTIAGO_DEL_ESTERO"
  | "TIERRA_DEL_FUEGO"
  | "TUCUMAN";

export const PROVINCE_LABELS: Record<Province, string> = {
  BUENOS_AIRES: "Buenos Aires",
  CABA: "Ciudad Autónoma de Buenos Aires",
  CATAMARCA: "Catamarca",
  CHACO: "Chaco",
  CHUBUT: "Chubut",
  CORDOBA: "Córdoba",
  CORRIENTES: "Corrientes",
  ENTRE_RIOS: "Entre Ríos",
  FORMOSA: "Formosa",
  JUJUY: "Jujuy",
  LA_PAMPA: "La Pampa",
  LA_RIOJA: "La Rioja",
  MENDOZA: "Mendoza",
  MISIONES: "Misiones",
  NEUQUEN: "Neuquén",
  RIO_NEGRO: "Río Negro",
  SALTA: "Salta",
  SAN_JUAN: "San Juan",
  SAN_LUIS: "San Luis",
  SANTA_CRUZ: "Santa Cruz",
  SANTA_FE: "Santa Fe",
  SANTIAGO_DEL_ESTERO: "Santiago del Estero",
  TIERRA_DEL_FUEGO: "Tierra del Fuego",
  TUCUMAN: "Tucumán",
};

/** Provincias ordenadas por su nombre visible. */
export const PROVINCES = (Object.keys(PROVINCE_LABELS) as Province[]).sort((a, b) =>
  PROVINCE_LABELS[a].localeCompare(PROVINCE_LABELS[b], "es"),
);

/** Contrato de StoreController.StoreResponse. */
export interface Store {
  id: string;
  name: string;
  addressLine: string;
  city: string;
  province: Province;
  pickupNotes: string | null;
  status: "ACTIVE" | "ARCHIVED";
  createdAt: string;
  updatedAt: string;
}

export interface StoreInput {
  name: string;
  addressLine: string;
  city: string;
  province: Province;
  pickupNotes: string | null;
}

export const STORE_LIMITS = { nameMax: 100, addressMax: 200, cityMax: 100, notesMax: 500 } as const;

const BASE = "/bookstore/stores";

export function listStores(includeArchived: boolean): Promise<Store[]> {
  return apiRequest<Store[]>("GET", `${BASE}?includeArchived=${includeArchived}`);
}

export function createStore(input: StoreInput): Promise<Store> {
  return apiRequest<Store>("POST", BASE, input);
}

/** Cambio parcial; notas vacías ("") se borran. */
export function updateStore(id: string, changes: Partial<StoreInput> & { pickupNotes?: string | null }): Promise<Store> {
  return apiRequest<Store>("PATCH", `${BASE}/${encodeURIComponent(id)}`, changes);
}

export function archiveStore(id: string): Promise<void> {
  return apiRequest<void>("POST", `${BASE}/${encodeURIComponent(id)}/archive`);
}
