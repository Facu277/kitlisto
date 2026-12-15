# Despliegue de la demo: Neon (base) + Render (backend y frontend)

Demo pública con **datos sintéticos** y **solo proveedores fake** (perfil `demo`). No hay pagos, emails ni WhatsApp reales.

```
navegador ──HTTPS──> kitlisto-web (Render, Next.js) ──/api/v1/** proxy HTTPS──> kitlisto-api (Render, Docker Java 25)
                                                                                     │ TLS (sslmode=require)
                                                                                     ▼
                                                                              Neon PostgreSQL (base kitlisto)
```

El navegador solo habla con el frontend. Next reenvía `/api/v1/**` al backend, así las cookies `__Host-` quedan en el
dominio del frontend y no hace falta CORS.

## 0. Barrera de base de datos: excepción para Neon

`ProviderSafetyCheck` solo admite la base en `localhost`, `127.0.0.1`, `::1` o `postgres`. La única excepción es la base
gestionada de la demo, y se activa solo si se cumplen **todas** estas condiciones (si no, el backend aborta el arranque):

- `KITLISTO_ALLOWED_DB_HOST` nombra el host de forma explícita (propiedad `kitlisto.database.managed-host`);
- el perfil activo es `demo` y ningún otro;
- el host es de Neon (`*.neon.tech`);
- la URL usa ese host como único host (sin listas de failover ni `host=`/`PGHOST`);
- la URL exige TLS: `KITLISTO_DB_SSLMODE=require` (o `verify-ca`/`verify-full`), sin `ssl=false`.

Tests: `ProviderSafetyManagedDatabaseTest` y `DeployConfigTest`.

## 1. Preparar el repositorio

1. Tests verdes en local: `cd backend && ./mvnw verify` y `cd frontend && npm test && npm run lint && npm run typecheck`.
2. Commit y push a `main` de: la excepción de `ProviderSafetyCheck` y sus tests, `backend/Dockerfile`, `backend/.dockerignore`, `infra/neon/roles.sql`, los cambios de
   `application.yml` / `application-demo.yml` (sslmode y `PORT`) y sus tests en `backend/src/test/java/com/kitlisto/deploy/`.
3. Generar los secretos (Git Bash), cada uno distinto, y guardarlos en un gestor de contraseñas, **nunca en el repo**:

   ```bash
   openssl rand -base64 36   # KITLISTO_MIGRATOR_PASSWORD
   openssl rand -base64 36   # KITLISTO_APP_PASSWORD
   openssl rand -base64 36   # KITLISTO_AUDIT_HMAC_KEY (>= 32 caracteres)
   openssl rand -base64 36   # KITLISTO_MFA_KEY        (>= 32 caracteres)
   openssl rand -base64 18   # KITLISTO_SEED_PASSWORD  (contraseña de las cuentas demo)
   ```

## 2. Neon (base de datos)

1. Crear proyecto en <https://console.neon.tech>. Región: **AWS US East 2 (Ohio)**, la misma zona que el backend en
   Render (Ohio) para que cada consulta no cruce el continente. Postgres 17.
2. En *Databases* crear la base **`kitlisto`** (dueño: `neondb_owner`).
3. En *Connect*, elegir base `kitlisto`, rol `neondb_owner` y **desactivar "Connection pooling"** (cadena directa,
   host sin `-pooler`). Copiar la cadena `postgresql://neondb_owner:...@ep-xxxx.us-east-2.aws.neon.tech/kitlisto?sslmode=require`.
4. Crear los roles una sola vez (requiere `psql`; sirve el del contenedor local):

   ```bash
   psql "<cadena directa de neondb_owner>" -v ON_ERROR_STOP=1 \
        -v mig_pw="<KITLISTO_MIGRATOR_PASSWORD>" -v app_pw="<KITLISTO_APP_PASSWORD>" -v dbname=kitlisto \
        -f infra/neon/roles.sql
   ```

   Sin `psql` instalado:

   ```bash
   docker run --rm -i -v "$PWD/infra/neon:/sql:ro" postgres:17 psql "<cadena directa>" -v ON_ERROR_STOP=1 \
        -v mig_pw="..." -v app_pw="..." -v dbname=kitlisto -f /sql/roles.sql
   ```

   Resultado: `kitlisto_migrator` es dueño de la base (lo usa Flyway) y `kitlisto_app` solo tiene DML bajo RLS. Las
   tablas las crea Flyway en el primer arranque del backend; no hay que correr migraciones a mano.
5. Anotar el host (`ep-xxxx.us-east-2.aws.neon.tech`); las contraseñas no hace falta volver a pedirlas a Neon.

## 3. Render: backend (`kitlisto-api`)

*New → Web Service →* repositorio `Facu277/kitlisto`.

| Campo | Valor |
|---|---|
| Language / Runtime | **Docker** |
| Branch | `main` |
| Root Directory | `backend` |
| Dockerfile Path | `./Dockerfile` |
| Region | **Ohio** |
| Health Check Path | `/actuator/health` |

Variables de entorno (*Environment*):

| Variable | Valor |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `demo` (ya viene en la imagen; dejarla explícita) |
| `KITLISTO_DB_HOST` | `ep-xxxx.us-east-2.aws.neon.tech` (host directo, sin `-pooler`) |
| `KITLISTO_DB_PORT` | `5432` |
| `KITLISTO_DB_NAME` | `kitlisto` |
| `KITLISTO_DB_SSLMODE` | `require` |
| `KITLISTO_ALLOWED_DB_HOST` | el mismo host que `KITLISTO_DB_HOST` (habilita la excepción de la barrera) |
| `KITLISTO_MIGRATOR_PASSWORD` | secreto generado |
| `KITLISTO_APP_PASSWORD` | secreto generado |
| `KITLISTO_AUDIT_HMAC_KEY` | secreto generado |
| `KITLISTO_MFA_KEY` | secreto generado |
| `KITLISTO_SEED_PASSWORD` | secreto generado (crea las cuentas demo; sin ella no hay usuarios) |

No definir `PORT`: Render la asigna y `application-demo.yml` la usa.

Deploy y verificar: `https://kitlisto-api.onrender.com/actuator/health` → `{"status":"UP",...}`. En los logs debe verse
Flyway aplicando las migraciones la primera vez.

## 4. Render: frontend (`kitlisto-web`)

*New → Web Service →* mismo repositorio.

| Campo | Valor |
|---|---|
| Language / Runtime | **Node** |
| Branch | `main` |
| Root Directory | `frontend` |
| Region | Ohio |
| Build Command | `npm ci && npm run build` |
| Start Command | `node scripts/next.mjs start --hostname 0.0.0.0 --port $PORT` |
| Health Check Path | `/` |

El `npm start` del repo escucha solo en `127.0.0.1:3000` (local); en Render hay que escuchar en `0.0.0.0` y en `$PORT`,
por eso se usa el Start Command de arriba.

Variables de entorno:

| Variable | Valor |
|---|---|
| `NODE_VERSION` | `24` (el `package.json` exige Node >= 24) |
| `KITLISTO_API_ORIGIN` | `https://kitlisto-api.onrender.com` (sin barra final; https obligatorio) |
| `NEXT_PUBLIC_KITLISTO_DEMO_PASSWORD` | igual a `KITLISTO_SEED_PASSWORD` (opcional: activa el acceso rápido del login) |

Ojo: `KITLISTO_API_ORIGIN` y las `NEXT_PUBLIC_*` se leen **al compilar**. Si se cambian, hacer *Manual Deploy →
Clear build cache & deploy*. `NEXT_PUBLIC_KITLISTO_DEMO_PASSWORD` queda visible en el JavaScript público: cualquiera
puede entrar a las cuentas demo (es la intención del acceso rápido; no usar esa contraseña en otro lado).

## 5. Comprobación final

1. Abrir `https://kitlisto-web.onrender.com`, iniciar sesión con una cuenta demo.
2. En DevTools → Application → Cookies: `__Host-KL_SESSION` y `__Host-XSRF-TOKEN` con `Secure` y `HttpOnly` (sesión).
3. Hacer una escritura (p. ej. crear un pedido de prueba) para comprobar CSRF a través del proxy.

## Limitaciones conocidas del plan gratuito

- **Render free** apaga el servicio tras ~15 min sin tráfico; el backend Java tarda ~1 min en volver. El primer pedido
  puede fallar por timeout del proxy: recargar. 512 MB de RAM: la imagen usa `-XX:MaxRAMPercentage=75`.
- **Neon free** suspende la base sin uso; la primera conexión tarda un poco más.
- **IP de cliente y rate limit**: el backend recibe las solicitudes desde el servidor del frontend, así que
  `getRemoteAddr()` es la IP de salida de `kitlisto-web` para todos los usuarios y los límites por IP se comparten.
  Aceptable para una demo; corregirlo requiere confiar en `X-Forwarded-For` del proxy (`KITLISTO_TRUSTED_PROXIES`)
  y es un cambio de seguridad a revisar aparte.
