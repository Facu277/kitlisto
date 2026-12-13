# Arquitectura tecnológica

## Estilo
Monolito modular + API REST + frontend desacoplado. No microservicios en MVP: priorizar consistencia de stock, pedido y pago.

## Stack
- Backend: Java 25 LTS, Spring Boot 4.x estable compatible, Spring Security, Spring Data JPA/Hibernate, Bean Validation, Flyway, Maven, OpenAPI.
- Frontend: Next.js estable, React, TypeScript, Tailwind CSS, componentes accesibles.
- DB: PostgreSQL estable.
- Infra: Docker Compose, CI, logs estructurados; Redis y observabilidad avanzada opcionales.
- Tests: JUnit, Mockito, pruebas integración y E2E.

## Módulos
identity, tenancy, institutions, academics, schoollists, catalog, mappings, kits, marketplace, inventory, orders, payments, messaging, notifications, subscriptions, compliance, administration, audit.

## Multi-tenancy
Base/esquema compartido con tenant_id en tablas comerciales. Tenant se resuelve desde sesión/membership autenticado. Evaluar PostgreSQL RLS como defensa adicional, no sustituto de autorización. Tests de acceso cruzado obligatorios.

## Puertos/adaptadores
PaymentProvider, EmailSender, WhatsAppLinkGenerator, FileStorage, SubscriptionProvider y Clock. Perfiles local/test/demo usan exclusivamente fake. En esos perfiles, la aplicación debe fallar si detecta credenciales reales o configuración de proveedores externos.
