# KitListo — Agentes IA para Claude Code

Copiar `.claude/agents/` a la raíz del repositorio. Los agentes son subagentes especializados; el agente principal coordina. Leer `AGENT_WORKFLOW.md` y `CLAUDE.md`.

Agentes: arquitecto, backend Java, frontend, base de datos, QA, seguridad/privacidad, DevOps y analista funcional.

No invocar varios agentes para editar simultáneamente los mismos archivos. Acordar contratos antes de trabajo paralelo. Ningún agente puede usar datos reales ni servicios externos en pruebas.

## Ejecución local

Requisitos: Java 25, Docker Desktop (Compose v2+). Maven no es necesario: se usa el wrapper `backend/mvnw`.

```bash
# 1. Base de datos local (solo escucha en 127.0.0.1:5434; 5434 evita chocar con un PostgreSQL instalado en 5432)
docker compose -f infra/docker-compose.yml up -d

# 2. Pruebas completas (unitarias, módulos, arquitectura e integración con Testcontainers)
cd backend && ./mvnw verify

# 3. Levantar el backend en perfil local (escucha solo en 127.0.0.1:8090; cambiar con KITLISTO_API_PORT)
#    Con KITLISTO_SEED_PASSWORD (>= 12 caracteres, elegida por vos, nunca versionada) se crean usuarios sintéticos:
#    owner.norte@example.test, staff.norte@example.test, owner.sur@example.test, staff.sur@example.test
#    e instituciones ficticias: admin.escuela.norte@example.test (VERIFIED, con listas publicadas)
#    y admin.jardin.sur@example.test (PENDING: no puede publicar).
#    Admin de plataforma: admin@example.test. En su primer ingreso configura el segundo factor (TOTP) cargando a mano
#    la clave en una app autenticadora; después entra con contraseña + código y administra cuentas en /admin.
#    El demo exige KITLISTO_AUDIT_HMAC_KEY y KITLISTO_MFA_KEY (>= 32 caracteres cada una); local y test traen valores de desarrollo.
#    Planes simulados (6c): BASICO (5 ofertas publicadas, sin pago online) y PRO; el seed deja libreria-ejemplo-norte en PRO.
#    Comisión simulada sobre pagos online aprobados: KITLISTO_COMMISSION_PERCENT (por defecto 3). No se cobra ni factura.
KITLISTO_SEED_PASSWORD='<tu-contraseña-local>' ./mvnw spring-boot:run   # perfil local por defecto
curl http://127.0.0.1:8090/actuator/health
```

### Frontend (Next.js)

Requisitos: Node 24 LTS.

```bash
cd frontend
npm ci
npm run dev        # http://127.0.0.1:3000 (login, inicio y catálogo de solo lectura)
npm run lint && npm run typecheck && npm test && npm run build
```

- **Proxy del mismo origen**: Next reenvía `/api/v1/**` al backend (`KITLISTO_API_ORIGIN`, por defecto `http://127.0.0.1:8090`). Así las cookies de sesión (HttpOnly) y CSRF quedan en el host del frontend y no hace falta CORS. Solo se acepta `http` hacia loopback o `https` explícito; otro valor aborta el arranque.
- La telemetría de Next.js se desactiva siempre (`scripts/next.mjs`). No se cargan fuentes ni recursos externos.
- La autorización la decide siempre el backend; el frontend solo adapta la interfaz.
- En local todas las solicitudes llegan al backend desde 127.0.0.1 (el proxy), así que el límite de intentos de login por IP se comparte entre pestañas o navegadores locales.

Estructura: `backend/` (Spring Boot, monolito modular), `frontend/` (Next.js, App Router), `infra/` (Docker Compose), `docs/product/` (especificación).

### Solo proveedores fake

Los perfiles `local`, `test` y `demo` son los únicos admitidos. Pagos, email, WhatsApp, archivos y suscripciones usan exclusivamente implementaciones fake (`com.kitlisto.providers.fake`). El arranque **se aborta** (`UnsafeProviderConfigurationException`) si:

- se activa otro perfil;
- `kitlisto.providers.mode` es distinto de `fake` o hay otra propiedad `kitlisto.providers.*`;
- existe configuración o credencial de un servicio externo, como `spring.mail.*`, `SMTP_*`, `MERCADOPAGO_*`, `STRIPE_*`, `AWS_ACCESS_KEY_ID`, `TWILIO_*` u otras (lista completa en `ProviderSafetyCheck`), incluso como variable de entorno de tu sesión;
- un bean de un puerto de proveedor no es fake.

Si tu terminal tiene alguna de esas variables por otro proyecto, ejecuta el backend en una sesión sin ellas.
