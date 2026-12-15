import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

export default defineConfig([
  ...nextVitals,
  ...nextTs,
  {
    rules: {
      // Sin console en el código de la app: evita registrar credenciales o datos personales por descuido.
      "no-console": "error",
    },
  },
  globalIgnores([".next/**", ".next-e2e/**", "out/**", "coverage/**", "next-env.d.ts", "playwright-report/**", "e2e/.artifacts/**"]),
]);
