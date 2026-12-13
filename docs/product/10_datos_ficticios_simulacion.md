# Datos ficticios y simulación obligatoria

## Prohibición
No importar listas reales, contactos, credenciales, teléfonos, correos ni datos de escuelas/comercios/personas reales. Todos los seeds, demos y pruebas son sintéticos. Usar dominios reservados como `example.test`.

## Proveedores fake
- FakePaymentProvider: APPROVED, PENDING, REJECTED, EXPIRED, REFUNDED_SIMULATED.
- FakeEmailSender: registra evento en buzón/log local, no SMTP ni API.
- FakeWhatsAppLinkGenerator: construye texto/URL, no abre ni envía.
- FakeFileStorage: almacenamiento temporal/local, sin bucket externo.
- FakeSubscriptionProvider: simula estado, renovación y comisión sin cobros.
- Clock inyectable para pruebas de vencimientos.

## Perfiles
`local`, `test`, `demo` solo pueden cargar implementaciones fake. Probar que no se inicializan SDK ni clientes HTTP externos. No incluir secretos reales en `.env.example`. Bloquear egress en CI si es posible.

## Dataset
Instituciones ficticias; dos ciclos de prueba; niveles Inicial/Primario; salas de 3, 4 y 5; grados configurables; cinco librerías ficticias; usuarios `example.test`; productos y ofertas inventados; pedidos y conversaciones sintéticos. Marcar registros demo con `is_demo` o `data_origin=synthetic`.
