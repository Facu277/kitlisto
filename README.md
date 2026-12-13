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

# 3. Levantar el backend en perfil local
./mvnw spring-boot:run          # perfil local por defecto
curl http://localhost:8080/actuator/health
```

Estructura: `backend/` (Spring Boot, monolito modular), `infra/` (Docker Compose), `docs/product/` (especificación). `frontend/` llega en la Fase 1c.

### Solo proveedores fake

Los perfiles `local`, `test` y `demo` son los únicos admitidos. Pagos, email, WhatsApp, archivos y suscripciones usan exclusivamente implementaciones fake (`com.kitlisto.providers.fake`). El arranque **se aborta** (`UnsafeProviderConfigurationException`) si:

- se activa otro perfil;
- `kitlisto.providers.mode` es distinto de `fake` o hay otra propiedad `kitlisto.providers.*`;
- existe configuración o credencial de un servicio externo, como `spring.mail.*`, `SMTP_*`, `MERCADOPAGO_*`, `STRIPE_*`, `AWS_ACCESS_KEY_ID`, `TWILIO_*` u otras (lista completa en `ProviderSafetyCheck`), incluso como variable de entorno de tu sesión;
- un bean de un puerto de proveedor no es fake.

Si tu terminal tiene alguna de esas variables por otro proyecto, ejecuta el backend en una sesión sin ellas.
