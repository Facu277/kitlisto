# KitListo

Marketplace de **kits de útiles escolares**: la escuela publica la lista oficial de cada grado, las librerías arman el
kit con esa lista y le ponen precio, y el comprador compara ofertas, reserva sin crear una cuenta y retira en el local.

> Proyecto de demostración: **solo datos ficticios** y **proveedores simulados** (pagos, email, WhatsApp). No procesa
> pagos reales, no envía emails y no guarda datos de alumnos.

## Qué hace

| Rol | Puede |
|---|---|
| **Comprador** (sin cuenta) | Buscar la escuela, elegir la lista del grado, ver qué incluye cada kit, comparar hasta 3 ofertas, reservar con pago en el local, seña u online (simulado), seguir el pedido con un enlace privado y escribirle a la librería |
| **Institución** | Definir ciclos, grados y divisiones; armar y publicar las listas (solo si la plataforma la verificó) |
| **Librería** | Cargar su catálogo (a mano o con CSV), sucursales de retiro, armar ofertas a partir de las listas publicadas, gestionar pedidos y consultas; plan Básico o Pro (simulado) |
| **Admin de plataforma** (con segundo factor) | Dar de alta, verificar y suspender cuentas, cambiar planes, moderar denuncias, ver comisiones simuladas, la auditoría y el buzón de emails simulados |

Reglas del negocio: un pedido pertenece a una sola librería, la reserva dura 48 h hasta que la librería la confirma, y
cada cuenta (librería o institución) ve solo sus datos (aislamiento por *tenant* en el backend con RLS de PostgreSQL).

## Stack

- **Backend:** Java 25, Spring Boot 4 (monolito modular con Spring Modulith), PostgreSQL 18 con Row-Level Security,
  Flyway, ArchUnit, Testcontainers. Contrato OpenAPI en `docs/api/openapi.json`.
- **Frontend:** Next.js 16 (App Router), React 19, TypeScript, Tailwind CSS 4, Vitest, Playwright.
- **Infra:** Docker Compose para la base local; CI en GitHub Actions (gitleaks, backend, frontend y E2E).

## Estructura

```
backend/    API Spring Boot (módulos: identity, tenancy, academics, schoollists, catalog, mappings, stores, offers, marketplace, orders, messaging, audit, providers)
frontend/   Next.js: portal del comprador (/kits), panel de librerías e instituciones, administración (/admin)
infra/      Docker Compose (base local y la de E2E) y scripts de roles de la base
docs/       Especificación del producto, contrato de la API y revisiones de seguridad
```

## Inicio rápido

Requisitos: Java 25, Node 24 LTS y Docker Desktop. Maven no hace falta (se usa `backend/mvnw`).

```bash
# 1. Base de datos local (127.0.0.1:5434)
docker compose -f infra/docker-compose.yml up -d

# 2. Backend con las cuentas de demostración (127.0.0.1:8090)
cd backend && KITLISTO_SEED_PASSWORD='zMKECv2AlDWoX93tFl0Omcgu' ./mvnw spring-boot:run

# 3. Frontend con botones de acceso rápido en el login (http://127.0.0.1:3000)
cd frontend && npm ci && NEXT_PUBLIC_KITLISTO_DEMO_PASSWORD='zMKECv2AlDWoX93tFl0Omcgu' npm run build && npm run start
```

Después abrí http://127.0.0.1:3000/login y elegí una cuenta, o http://127.0.0.1:3000/kits para entrar como comprador.

## Desarrollo con agentes de Claude Code

El repositorio incluye subagentes especializados en `.claude/agents/` (arquitectura, backend, frontend, base de datos,
QA, seguridad, DevOps y producto). Las reglas de trabajo están en `CLAUDE.md` y `AGENT_WORKFLOW.md`: nada de datos
reales ni servicios externos en pruebas, y no editar en paralelo los mismos archivos.

## Ejecución local

Requisitos: Java 25, Docker Desktop (Compose v2+). Maven no es necesario: se usa el wrapper `backend/mvnw`.

```bash
# 1. Base de datos local (solo escucha en 127.0.0.1:5434; 5434 evita chocar con un PostgreSQL instalado en 5432)
docker compose -f infra/docker-compose.yml up -d

# 2. Pruebas completas (unitarias, módulos, arquitectura e integración con Testcontainers)
cd backend && ./mvnw verify

# 3. Levantar el backend en perfil local (escucha solo en 127.0.0.1:8090; cambiar con KITLISTO_API_PORT)
#    Con KITLISTO_SEED_PASSWORD (>= 12 caracteres; la de la demo local figura en «Cuentas de demostración») se crean usuarios sintéticos:
#    owner.norte@example.test, staff.norte@example.test, owner.sur@example.test, staff.sur@example.test
#    e instituciones ficticias: admin.escuela.norte@example.test (VERIFIED, con listas publicadas)
#    y admin.jardin.sur@example.test (PENDING: no puede publicar).
#    Admin de plataforma: admin@example.test. En su primer ingreso configura el segundo factor (TOTP) cargando a mano
#    la clave en una app autenticadora; después entra con contraseña + código y administra cuentas en /admin.
#    Sin email real: los enlaces de invitación y de pedidos/consultas se ven en /admin/emails (buzón simulado,
#    en memoria: se vacía al reiniciar el backend).
#    El demo exige KITLISTO_AUDIT_HMAC_KEY y KITLISTO_MFA_KEY (>= 32 caracteres cada una); local y test traen valores de desarrollo.
#    Planes simulados (6c): BASICO (5 ofertas publicadas, sin pago online) y PRO; el seed deja libreria-ejemplo-norte en PRO.
#    Comisión simulada sobre pagos online aprobados: KITLISTO_COMMISSION_PERCENT (por defecto 3). No se cobra ni factura.
KITLISTO_SEED_PASSWORD='<tu-contraseña-local>' ./mvnw spring-boot:run   # perfil local por defecto
curl http://127.0.0.1:8090/actuator/health
```

## Cuentas de demostración (solo local, datos ficticios)

Contraseña de la demo local para **todas** las cuentas sintéticas: `zMKECv2AlDWoX93tFl0Omcgu`

| Cuenta | Email | Qué permite |
|---|---|---|
| Librería Norte, propietario | `owner.norte@example.test` | Catálogo, sucursales, ofertas, pedidos, plan |
| Librería Norte, empleado | `staff.norte@example.test` | Solo lectura (prepara pedidos) |
| Librería Sur, propietario | `owner.sur@example.test` | Otra librería (aislamiento entre cuentas) |
| Librería Sur, empleado | `staff.sur@example.test` | Solo lectura |
| Escuela Norte (verificada) | `admin.escuela.norte@example.test` | Arma y publica listas escolares |
| Jardín Sur (sin verificar) | `admin.jardin.sur@example.test` | Prepara listas, no puede publicarlas |
| Admin de plataforma | `admin@example.test` | Cuentas, planes, denuncias, auditoría, emails simulados. Pide el código TOTP |
| Comprador | sin cuenta | http://127.0.0.1:3000/kits: buscar, comparar, reservar y pagar (simulado) |

Para levantarla con accesos rápidos (un botón por cuenta en el login, más «Entrar como comprador y ver las ofertas»):

```bash
docker compose -f infra/docker-compose.yml up -d
cd backend && KITLISTO_SEED_PASSWORD='zMKECv2AlDWoX93tFl0Omcgu' ./mvnw spring-boot:run       # API en 127.0.0.1:8090
cd frontend && NEXT_PUBLIC_KITLISTO_DEMO_PASSWORD='zMKECv2AlDWoX93tFl0Omcgu' npm run build && npm run start   # http://127.0.0.1:3000
```

> Esta contraseña es pública (está en el repositorio): úsala solo en tu máquina, con datos sintéticos. Para una demo
> expuesta a internet, elegí otra en `KITLISTO_SEED_PASSWORD` y no definas `NEXT_PUBLIC_KITLISTO_DEMO_PASSWORD`
> (sin esa variable el login no muestra los botones). Importante: el admin configura su segundo factor en el primer
> ingreso, así que en un despliegue público entrá vos primero como `admin@example.test`.

## Frontend (Next.js)

Requisitos: Node 24 LTS.

```bash
cd frontend
npm ci
npm run dev        # http://127.0.0.1:3000
npm run lint && npm run typecheck && npm test && npm run build
```

- **Proxy del mismo origen**: Next reenvía `/api/v1/**` al backend (`KITLISTO_API_ORIGIN`, por defecto `http://127.0.0.1:8090`). Así las cookies de sesión (HttpOnly) y CSRF quedan en el host del frontend y no hace falta CORS. Solo se acepta `http` hacia loopback o `https` explícito; otro valor aborta el arranque.
- La telemetría de Next.js se desactiva siempre (`scripts/next.mjs`). No se cargan fuentes ni recursos externos.
- La autorización la decide siempre el backend; el frontend solo adapta la interfaz.
- En local todas las solicitudes llegan al backend desde 127.0.0.1 (el proxy), así que el límite de intentos de login por IP se comparte entre pestañas o navegadores locales.

## Pruebas E2E (Playwright)

```bash
cd frontend
npm run e2e        # KITLISTO_E2E_MAVEN_OFFLINE=1 para que Maven no use la red
```

- Levanta un entorno propio y efímero: Postgres en Docker en el puerto 5435 y en memoria (`infra/docker-compose.e2e.yml`), backend en 8091 y frontend en 3001, compilado en `.next-e2e`. No toca la base de desarrollo (5434) y al terminar apaga todo.
- La contraseña de los usuarios sintéticos se genera en cada corrida y no se imprime. Al final revisa que los logs del backend y del frontend no contengan datos de prueba sensibles ni líneas `ERROR`.
- Usa el navegador instalado (Edge en Windows, Chrome en Linux; se puede cambiar con `KITLISTO_E2E_CHANNEL`). No descarga navegadores ni guarda trazas, capturas ni videos.
- Recorre en orden: la institución publica una lista; la librería asigna productos, arma y publica la oferta; el comprador reserva con seña, prueba un pago rechazado y uno aprobado (simulados) y escribe un mensaje; la librería confirma y responde; otra librería no ve el pedido; el admin entra con TOTP, suspende y reactiva la librería, cambia su plan y da de alta una cuenta nueva que se activa con el enlace del buzón simulado.
- En CI corre el job `e2e` después de los jobs backend y frontend, con la salida a internet bloqueada salvo los registros de dependencias.

## Documentación

- Especificación del producto: `docs/product/` (contexto, requisitos, roles, reglas, modelo de datos, API, seguridad, pruebas y roadmap).
- Contrato de la API: `docs/api/openapi.json`, verificado por `OpenApiContractIT` (ver `docs/api/README.md`).
- Revisión de seguridad: `docs/security/revision-fase6.md`.

## Solo proveedores fake

Los perfiles `local`, `test` y `demo` son los únicos admitidos. Pagos, email, WhatsApp, archivos y suscripciones usan exclusivamente implementaciones fake (`com.kitlisto.providers.fake`). El arranque **se aborta** (`UnsafeProviderConfigurationException`) si:

- se activa otro perfil;
- `kitlisto.providers.mode` es distinto de `fake` o hay otra propiedad `kitlisto.providers.*`;
- existe configuración o credencial de un servicio externo, como `spring.mail.*`, `SMTP_*`, `MERCADOPAGO_*`, `STRIPE_*`, `AWS_ACCESS_KEY_ID`, `TWILIO_*` u otras (lista completa en `ProviderSafetyCheck`), incluso como variable de entorno de tu sesión;
- un bean de un puerto de proveedor no es fake.

Si tu terminal tiene alguna de esas variables por otro proyecto, ejecuta el backend en una sesión sin ellas.

## Estado

MVP completo de las fases 1 a 6 (identidad y tenancy, listas escolares, catálogo, ofertas, pedidos y administración),
con pruebas unitarias, de integración, de contrato y E2E. No hay perfil de producción: solo `local`, `test` y `demo`.
