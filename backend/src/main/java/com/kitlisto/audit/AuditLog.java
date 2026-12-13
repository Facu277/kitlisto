package com.kitlisto.audit;

/** Registro de eventos de auditoria. */
public interface AuditLog {

    /**
     * Inserta el evento. Se une a la transaccion en curso (los casos de uso de tenant auditan de forma atomica con
     * el cambio); si no hay una abre otra. Reglas de contexto:
     * <ul>
     *   <li>Si la transaccion ya esta fijada a un tenant, el evento debe ser de ese mismo tenant (IllegalStateException
     *       en otro caso) y no se modifica el contexto de quien llama.</li>
     *   <li>Si la transaccion no tiene contexto, un evento con tenant lo fija; un evento de plataforma
     *       (tenantId null) se escribe sin contexto.</li>
     *   <li>Un evento de plataforma dentro de una transaccion fijada a un tenant es un error (IllegalStateException):
     *       la politica RLS lo rechazaria; usar {@link #recordIndependent}.</li>
     * </ul>
     */
    void record(AuditEvent event);

    /**
     * Inserta el evento en una transaccion NUEVA e independiente (REQUIRES_NEW): sobrevive al rollback del caso de uso
     * que lo origina. Pensado para eventos FAILURE/DENIED (p. ej. una operacion rechazada que se revierte).
     */
    void recordIndependent(AuditEvent event);
}
