// Lanza la CLI de Next.js con la telemetría desactivada, en cualquier sistema operativo.
// KitListo no hace llamadas a servicios externos en local/test/demo: la telemetría de Next
// (telemetry.nextjs.org) se desactiva siempre, sin depender de la configuración de cada máquina.
import { spawnSync } from "node:child_process";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const nextBin = require.resolve("next/dist/bin/next");

const result = spawnSync(process.execPath, [nextBin, ...process.argv.slice(2)], {
  stdio: "inherit",
  env: { ...process.env, NEXT_TELEMETRY_DISABLED: "1" },
});

process.exit(result.status ?? 1);
