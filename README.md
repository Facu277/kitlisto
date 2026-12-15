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

### Cuentas de demostración (solo local, datos ficticios)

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
> (sin esa variable el login no muestra los botones). El admin sigue protegido por su segundo factor.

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

### Pruebas E2E (Playwright)

```bash
cd frontend
npm run e2e        # KITLISTO_E2E_MAVEN_OFFLINE=1 para que Maven no use la red
```

- Levanta un entorno propio y efímero: Postgres en Docker en el puerto 5435 y en memoria (`infra/docker-compose.e2e.yml`), backend en 8091 y frontend en 3001, compilado en `.next-e2e`. No toca la base de desarrollo (5434) y al terminar apaga todo.
- La contraseña de los usuarios sintéticos se genera en cada corrida y no se imprime. Al final revisa que los logs del backend y del frontend no contengan datos de prueba sensibles ni líneas `ERROR`.
- Usa el navegador instalado (Edge en Windows, Chrome en Linux; se puede cambiar con `KITLISTO_E2E_CHANNEL`). No descarga navegadores ni guarda trazas, capturas ni videos.
- Recorre en orden: la institución publica una lista; la librería asigna productos, arma y publica la oferta; el comprador reserva con seña, prueba un pago rechazado y uno aprobado (simulados) y escribe un mensaje; la librería confirma y responde; otra librería no ve el pedido; el admin entra con TOTP, suspende y reactiva la librería, cambia su plan y da de alta una cuenta nueva que se activa con el enlace del buzón simulado.
- En CI corre el job `e2e` después de los jobs backend y frontend, con la salida a internet bloqueada salvo los registros de dependencias.

Contrato de la API: `docs/api/openapi.json`, verificado por `OpenApiContractIT` (ver `docs/api/README.md`). Revisión de seguridad de la Fase 6: `docs/security/revision-fase6.md`.

Estructura: `backend/` (Spring Boot, monolito modular), `frontend/` (Next.js, App Router), `infra/` (Docker Compose), `docs/product/` (especificación).

### Solo proveedores fake

Los perfiles `local`, `test` y `demo` son los únicos admitidos. Pagos, email, WhatsApp, archivos y suscripciones usan exclusivamente implementaciones fake (`com.kitlisto.providers.fake`). El arranque **se aborta** (`UnsafeProviderConfigurationException`) si:

- se activa otro perfil;
- `kitlisto.providers.mode` es distinto de `fake` o hay otra propiedad `kitlisto.providers.*`;
- existe configuración o credencial de un servicio externo, como `spring.mail.*`, `SMTP_*`, `MERCADOPAGO_*`, `STRIPE_*`, `AWS_ACCESS_KEY_ID`, `TWILIO_*` u otras (lista completa en `ProviderSafetyCheck`), incluso como variable de entorno de tu sesión;
- un bean de un puerto de proveedor no es fake.

Si tu terminal tiene alguna de esas variables por otro proyecto, ejecuta el backend en una sesión sin ellas.
