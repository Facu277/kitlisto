# Revisión de seguridad — cierre de Fase 6 (6d)

Fecha: 2026-12-15. Alcance: backend (Spring Boot), base de datos (PostgreSQL con RLS), frontend (Next.js) y CI.
Revisión interna sobre el código y las pruebas del repositorio; no reemplaza una auditoría externa ni una revisión legal.

## Qué se verificó y cómo

| Área | Verificación | Evidencia automatizada |
|---|---|---|
| Aislamiento por tenant | Toda tabla con `tenant_id` tiene RLS habilitado y forzado, con políticas; el rol de runtime no es dueño de nada ni puede hacer DDL | `DatabaseSecurityIT`, `TenantIsolationApiIT`, `SchoolListIsolationIT`, E2E «otra librería no ve el pedido ajeno» |
| Tenant desde el cliente | Ninguna operación recibe un parámetro de tenant; el filtro global rechaza `tenantId` | `OpenApiContractIT`, `ContractAndHardeningIT` |
| Autorización | Rechazo por defecto (`denyAll`); lista explícita de endpoints públicos; el STAFF solo lee en catálogo, sucursales, equivalencias y ofertas | `OpenApiContractIT` (barrido anónimo de las 80 operaciones protegidas), `AuthenticationIT`, `PlansIT` |
| Admin de plataforma | Segundo factor TOTP obligatorio, sesión corta, acciones auditadas, lectura de mensajes solo con denuncia abierta | `PlatformAdminIT`, `ModerationIT`, E2E del admin |
| Sesión y CSRF | Cookie HttpOnly SameSite=Lax (`__Host-` + Secure en demo), CSRF en toda escritura, Fetch Metadata, vencimiento por inactividad y absoluto, revocación | `AuthHardeningIT`, `SessionLifetimeIT`, `SessionRevocationIT` |
| Límites de intentos | Login, pedidos, portal, consultas e invitaciones | `AuthHardeningIT`, `LoginRateLimiterTest`, `OrderRateLimiterTest`, `MarketplaceRateLimiterTest`, `InquiryRateLimitFilterTest`, `InvitationRateLimitFilterTest`, `OrdersIT` |
| Enlaces privados | Token solo en cabecera hacia la API, guardado con hash, reenvío sin revelar existencia | `OrdersIT`, `InquiriesIT`, `DatabaseSecurityIT` |
| Logs y privacidad | Sin contraseñas, tokens, emails completos, teléfonos ni cuerpos de mensajes; el email simulado no incluye el mensaje | `LogHygieneIT`, `MessagingIT`; el runner E2E revisa los logs reales de cada corrida |
| Servicios externos | Solo proveedores fake en local, test y demo; sin llamadas salientes | `NoExternalCallsIT`, `FakeProvidersContextIT`, harden-runner en CI |
| SQL | Solo en `@Repository`, con parámetros; lo dinámico concatena constantes; LIKE escapa comodines | `SecurityArchitectureRulesTest` y revisión manual |
| Frontend | Sin `dangerouslySetInnerHTML`, almacenamiento local ni logs de datos; CSP con nonce, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY` | `csp.test.ts` y revisión manual |
| Dependencias | `npm audit`: 0 vulnerabilidades (producción y desarrollo). Dependabot para Maven, npm y Actions; acciones fijadas por SHA | — |

## Corregido en 6d

- La fecha de vigencia de una oferta se mostraba un día antes (`new Date("2027-03-31")` es medianoche UTC). Lo
  detectó el E2E; corregido en `formatDate` con su prueba.
- El contrato OpenAPI incluía `/error` (controlador interno de Spring). Ahora solo documenta `/api/v1/**`, con
  título, versión y el esquema de sesión por cookie.

## Corregido en 6e

- **Buzón simulado**: los enlaces de los emails simulados (invitaciones, pedidos, consultas) solo existían en la
  memoria del servidor, así que en la demo una cuenta nueva no se podía activar. Ahora el admin los ve en
  `/admin/emails`: destinatario enmascarado, sin texto de mensajes y con cada lectura auditada
  (`ADMIN_SIMULATED_EMAILS_READ`). Lo cubren `PlatformAdminIT`, `FakeEmailNoBodyTest` y el E2E de alta y activación.
- **Sesión vencida**: un 401 `UNAUTHENTICATED` en medio del uso lleva al login con un aviso, en lugar de mostrar
  un error genérico.
- **Límites de intentos** de consultas e invitaciones con pruebas propias.
- **Zona horaria única** (`BusinessTime`, America/Argentina/Buenos_Aires) en el backend; el frontend muestra fechas y
  horas en hora de Argentina, cualquiera sea la zona del navegador.

## Riesgos aceptados o pendientes (decisión del equipo)

Para la demo (datos sintéticos), los puntos 1 a 4 se aceptan tal como están; el 3 se cubre activando las alertas
de Dependabot al subir el repositorio a GitHub.


1. **Enlace privado en la URL de la página** (`/kits/pedido/{token}`, `/kits/consulta/{token}`): puede quedar en
   el historial del navegador o en una captura. Está mitigado (la API lo recibe solo por cabecera, `no-referrer`,
   reenvío del enlace, vencimiento y anonimización por plazo). Alternativa futura: canjear el enlace por una
   cookie de sesión del comprador.
2. **Borrado por plazo con denuncia abierta** (6b): el borrado de conversaciones no se pausa si hay una denuncia
   abierta. Requiere una revisión legal antes de producción.
3. **Dependencias Java sin escaneo de CVE en CI**: OWASP dependency-check necesita descargar la base NVD, y el CI
   bloquea la salida a internet. Por ahora la cobertura es Dependabot; evaluar un escaneo aprobado con su
   allowlist.
4. **Límite por IP detrás del proxy de Next en local**: todas las solicitudes llegan desde 127.0.0.1. En demo se
   usan `internal-proxies`. Configurarlo en cada despliegue.
5. **Planes y comisiones** (6c): son simulados. Antes de cobrar comisiones reales hace falta una revisión legal,
   contable e impositiva.
6. **Proveedores reales** (email, pagos, WhatsApp): no existen en esta versión. Integrarlos exige su propia
   revisión de seguridad y privacidad.
