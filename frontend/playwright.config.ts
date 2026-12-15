import { defineConfig } from "@playwright/test";

// E2E (Fase 6d). Se corre con `npm run e2e`, que levanta el entorno efímero (ver scripts/e2e.mjs) y pasa
// KITLISTO_E2E_BASE_URL y KITLISTO_E2E_PASSWORD. Usa el navegador ya instalado (Edge en Windows, Chrome en Linux):
// no se descargan navegadores. Sin trazas, capturas ni videos: podrían contener datos de pantalla.
const channel = process.env.KITLISTO_E2E_CHANNEL ?? (process.platform === "win32" ? "msedge" : "chrome");

export default defineConfig({
  testDir: "./e2e",
  outputDir: "./e2e/.artifacts/results",
  // Los recorridos comparten la base efímera y dependen del orden (lista → oferta → pedido → admin).
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  forbidOnly: !!process.env.CI,
  reporter: [["list"], ["html", { open: "never", outputFolder: "playwright-report" }]],
  use: {
    baseURL: process.env.KITLISTO_E2E_BASE_URL ?? "http://127.0.0.1:3001",
    channel,
    headless: true,
    locale: "es-AR",
    timezoneId: "America/Argentina/Buenos_Aires",
    trace: "off",
    screenshot: "off",
    video: "off",
  },
});
