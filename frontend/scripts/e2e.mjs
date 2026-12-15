// Corre las pruebas E2E (Playwright) contra un entorno efímero y propio:
//   Postgres en Docker (puerto 5435, en memoria) + backend (8091, perfil local, proveedores fake) + frontend (3001).
// No usa la base de desarrollo ni servicios externos. La contraseña de los usuarios sintéticos se genera en cada
// corrida y no se imprime. Al final revisa que los logs no contengan datos de prueba sensibles y apaga todo.
//
// Uso: npm run e2e [-- <args de playwright>]
// Variables opcionales: KITLISTO_E2E_MAVEN_OFFLINE=1 (Maven sin red), KITLISTO_E2E_KEEP=1 (no apagar al terminar).
/* eslint-disable no-console -- CLI del runner E2E: informa el progreso en la terminal (nunca datos de prueba). */
import { spawn, spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { createWriteStream, mkdirSync, readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { LOG_FORBIDDEN } from "../e2e/sensitive.mjs";

const frontend = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const root = resolve(frontend, "..");
const backend = join(root, "backend");
const artifacts = join(frontend, "e2e", ".artifacts");
mkdirSync(artifacts, { recursive: true });

const isWindows = process.platform === "win32";
const DB_PORT = process.env.KITLISTO_E2E_DB_PORT ?? "5435";
const API_PORT = process.env.KITLISTO_E2E_API_PORT ?? "8091";
const WEB_PORT = process.env.KITLISTO_E2E_WEB_PORT ?? "3001";
const API_ORIGIN = `http://127.0.0.1:${API_PORT}`;
const WEB_ORIGIN = `http://127.0.0.1:${WEB_PORT}`;
const seedPassword = randomBytes(18).toString("base64url");
const compose = [
  "compose",
  "-p",
  "kitlisto-e2e",
  "-f",
  join(root, "infra", "docker-compose.yml"),
  "-f",
  join(root, "infra", "docker-compose.e2e.yml"),
];

const children = [];

function run(command, args, options = {}) {
  const result = spawnSync(command, args, { stdio: "inherit", shell: false, ...options });
  if (result.status !== 0) throw new Error(`Falló: ${command} ${args[0] ?? ""} (código ${result.status})`);
}

function start(name, command, args, options) {
  const log = createWriteStream(join(artifacts, `${name}.log`));
  // En Windows, un .cmd se ejecuta con cmd.exe (argumentos fijos, no vienen del usuario).
  const [file, argv] = command.endsWith(".cmd") ? ["cmd.exe", ["/d", "/c", command, ...args]] : [command, args];
  const child = spawn(file, argv, { ...options, detached: !isWindows });
  child.stdout.pipe(log);
  child.stderr.pipe(log);
  children.push(child);
  return child;
}

function stop(child) {
  if (child.exitCode !== null) return;
  if (isWindows) spawnSync("taskkill", ["/pid", String(child.pid), "/T", "/F"], { stdio: "ignore" });
  else {
    try {
      process.kill(-child.pid, "SIGTERM");
    } catch {
      // ya terminó
    }
  }
}

async function waitFor(url, label, timeoutMs, child) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) throw new Error(`${label} terminó antes de estar listo (ver e2e/.artifacts)`);
    try {
      const response = await fetch(url);
      if (response.ok) return;
    } catch {
      // todavía no escucha
    }
    await new Promise((r) => setTimeout(r, 1000));
  }
  throw new Error(`${label} no respondió a tiempo`);
}

function checkLogs() {
  const leaks = [];
  for (const name of ["backend", "frontend"]) {
    const text = readFileSync(join(artifacts, `${name}.log`), "utf8");
    if (text.includes(seedPassword)) leaks.push(`${name}: contraseña de prueba`);
    for (const value of LOG_FORBIDDEN) if (text.includes(value)) leaks.push(`${name}: dato de prueba sensible`);
    if (/ ERROR /.test(text)) leaks.push(`${name}: hay líneas ERROR (revisar el log)`);
  }
  return leaks;
}

let exitCode = 1;
try {
  console.log("[e2e] Base efímera en el puerto", DB_PORT);
  run("docker", [...compose, "up", "-d", "--wait"], { env: { ...process.env, KITLISTO_E2E_DB_PORT: DB_PORT } });

  const env = {
    ...process.env,
    KITLISTO_DB_PORT: DB_PORT,
    KITLISTO_API_PORT: API_PORT,
    KITLISTO_SEED_PASSWORD: seedPassword,
    KITLISTO_PROVIDERS_MODE: "fake",
  };
  const mvn = join(backend, isWindows ? "mvnw.cmd" : "mvnw");
  const mvnArgs = ["-B", "-q", ...(process.env.KITLISTO_E2E_MAVEN_OFFLINE === "1" ? ["-o"] : []), "spring-boot:run"];
  console.log("[e2e] Backend en", API_ORIGIN);
  const api = start("backend", mvn, mvnArgs, { cwd: backend, env });

  console.log("[e2e] Compilando el frontend (.next-e2e) contra", API_ORIGIN);
  const webEnv = { ...process.env, KITLISTO_API_ORIGIN: API_ORIGIN, KITLISTO_NEXT_DIST_DIR: ".next-e2e" };
  run(process.execPath, ["scripts/next.mjs", "build"], { cwd: frontend, env: webEnv });
  const web = start(
    "frontend",
    process.execPath,
    ["scripts/next.mjs", "start", "--hostname", "127.0.0.1", "--port", WEB_PORT],
    { cwd: frontend, env: webEnv },
  );

  await waitFor(`${API_ORIGIN}/actuator/health`, "El backend", 300_000, api);
  await waitFor(`${WEB_ORIGIN}/login`, "El frontend", 120_000, web);

  const playwright = spawnSync(
    process.execPath,
    [join(frontend, "node_modules", "@playwright", "test", "cli.js"), "test", ...process.argv.slice(2)],
    {
      cwd: frontend,
      stdio: "inherit",
      env: { ...process.env, KITLISTO_E2E_BASE_URL: WEB_ORIGIN, KITLISTO_E2E_PASSWORD: seedPassword },
    },
  );
  exitCode = playwright.status ?? 1;

  const leaks = checkLogs();
  if (leaks.length > 0) {
    console.error("[e2e] Revisión de logs:", leaks.join("; "));
    exitCode = exitCode || 2;
  } else {
    console.log("[e2e] Logs sin datos de prueba sensibles ni errores.");
  }
} catch (error) {
  console.error("[e2e]", error instanceof Error ? error.message : error);
} finally {
  if (process.env.KITLISTO_E2E_KEEP !== "1") {
    children.forEach(stop);
    spawnSync("docker", [...compose, "down", "-v"], { stdio: "ignore" });
  }
}
process.exit(exitCode);
