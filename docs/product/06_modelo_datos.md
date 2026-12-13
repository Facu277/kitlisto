# Modelo de datos inicial

Entidades sugeridas:
- User, Role, UserRole
- Institution, InstitutionMembership
- AcademicYear, EducationLevel, Grade
- SchoolList, SchoolListItem
- Tenant, Store, TenantMembership
- ProductCategory, Brand, Product, ProductImage
- ProductMapping
- Kit, KitItem, KitOffer, PaymentConfiguration
- CustomerContact
- Order, OrderItemSnapshot, Payment
- Conversation, ConversationParticipant, Message
- NotificationEvent
- Plan, Subscription, CommissionRule
- AuditLog, LegalDocument, LegalAcceptance

## Reglas de persistencia
UUID para IDs públicos; dinero NUMERIC/DECIMAL, nunca float; moneda explícita (MVP ARS); timestamps UTC y presentación `America/Argentina/Jujuy`; `tenant_id` en tablas comerciales; FK, CHECK e índices; snapshot de orden; no almacenar tarjetas. SKU es interno al tenant, no clave global. Oferta referencia versión de lista. Datos históricos no se alteran al cambiar catálogo o lista.
