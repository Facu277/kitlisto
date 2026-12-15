/**
 * Accesos rápidos de la demo (solo datos sintéticos). Los botones del login aparecen únicamente si el frontend se
 * compila con NEXT_PUBLIC_KITLISTO_DEMO_PASSWORD (la misma contraseña que KITLISTO_SEED_PASSWORD del backend).
 * No usar en un entorno con datos reales.
 */
export interface DemoAccount {
  email: string;
  label: string;
  detail: string;
}

export const DEMO_ACCOUNTS: DemoAccount[] = [
  { email: "owner.norte@example.test", label: "Librería Norte · propietario", detail: "Plan, ofertas y pedidos" },
  { email: "staff.norte@example.test", label: "Librería Norte · empleado", detail: "Solo lectura" },
  { email: "owner.sur@example.test", label: "Librería Sur · propietario", detail: "Otra librería (aislamiento)" },
  { email: "staff.sur@example.test", label: "Librería Sur · empleado", detail: "Solo lectura" },
  {
    email: "admin.escuela.norte@example.test",
    label: "Escuela Norte · institución",
    detail: "Verificada: publica listas",
  },
  { email: "admin.jardin.sur@example.test", label: "Jardín Sur · institución", detail: "Sin verificar: no publica" },
  { email: "admin@example.test", label: "Admin de plataforma", detail: "Pide el código de tu app autenticadora" },
];

/** Contraseña de la demo inyectada al compilar (vacía = sin accesos rápidos). Acceso literal para que Next la inline. */
export const DEMO_PASSWORD: string = process.env.NEXT_PUBLIC_KITLISTO_DEMO_PASSWORD ?? "";
