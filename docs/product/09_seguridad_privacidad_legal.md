# Seguridad, privacidad y marco legal

## Datos mínimos
No recolectar datos personales de alumnos. Para pedidos, datos mínimos del adulto responsable: nombre y canal de contacto. No usar contactos para marketing sin base legal/consentimiento aplicable.

## Controles técnicos
Hash adaptativo de contraseñas; MFA para roles privilegiados cuando sea posible; HTTPS; cookies seguras; CSRF/CORS/rate limit; validación; protección XSS/SQLi; límites de archivos; secretos fuera del repositorio; auditoría; backups y restauración probada; retención y respuesta a incidentes. Logs sin tokens, contraseñas ni cuerpos de mensajes.

## Multi-tenant
Cada consulta/comando comercial valida tenant en backend. Probar intentos de acceder a IDs de otro comercio por URL, body, query y headers.

## Normativa a revisar con abogado argentino
- Ley 25.326 y Decreto 1558/2001.
- Normativa/criterios AAIP y registro de bases cuando corresponda.
- Ley 24.240 de Defensa del Consumidor.
- Código Civil y Comercial y reglas de contratación a distancia.
- Botón de arrepentimiento y obligaciones aplicables a marketplace.
- Requisitos fiscales de vendedores; facturación fuera del MVP.

El rol de tratamiento de datos depende de cada finalidad: la librería puede ser responsable de datos de clientes; KitListo puede tratar datos por cuenta de la librería y ser responsable de datos propios de cuentas, seguridad y suscripciones.

## Documentos
Términos para instituciones; contrato SaaS de librerías; acuerdo de tratamiento de datos; privacidad; condiciones de compra/reserva; cookies si aplican; consentimientos marketing separados; procedimientos de derechos y reclamos.

La librería debe identificarse como vendedor y responder por sus productos y obligaciones. KitListo deriva reclamos y presta el servicio tecnológico. Una cláusula no elimina derechos irrenunciables ni excluye responsabilidades legales que pudieran corresponder a la plataforma. Revisión profesional obligatoria antes del lanzamiento.
