package com.kitlisto.audit;

import com.kitlisto.shared.PageResult;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Lectura de la bitacora para el visor de administracion (6a). Se une a la transaccion de quien llama, que debe estar
 * en modo admin de plataforma: con cualquier otro contexto la politica RLS solo deja ver el tenant activo.
 */
public interface AuditQueries {

    /** Filtros opcionales (null = sin filtro). {@code accountId}: tenant. {@code from} inclusivo, {@code to} exclusivo. */
    record Filter(UUID accountId, String action, AuditOutcome outcome, Instant from, Instant to) {
    }

    /**
     * Fila del visor. {@code accountId}/{@code accountName}: libreria o institucion (null = evento de plataforma). La
     * metadata ya esta seudonimizada (sin emails, contrasenas ni texto de mensajes).
     */
    record Entry(UUID id, Instant createdAt, UUID accountId, String accountName, String actorType, UUID actorUserId,
                 String action, String entityType, UUID entityId, String outcome, String requestId,
                 Map<String, Object> metadata) {
    }

    PageResult<Entry> search(Filter filter, int page, int size);
}
