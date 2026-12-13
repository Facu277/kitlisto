/**
 * Auditoria append-only (tabla audit_log, con RLS). La API es {@link com.kitlisto.audit.AuditLog};
 * la implementacion JDBC es interna. Nunca registrar contrasenas, tokens, emails en claro ni contenido de mensajes.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Audit", allowedDependencies = {"tenancy", "shared"})
package com.kitlisto.audit;
