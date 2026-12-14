package com.kitlisto.stores;

import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Casos de uso de sucursales de la libreria activa. La auditoria registra la provincia y los NOMBRES de campos
 * modificados, nunca direcciones ni notas.
 */
@Service
@TenantTransactional
public class StoreService {

    private final StoreRepository stores;
    private final AuditLog audit;

    StoreService(StoreRepository stores, AuditLog audit) {
        this.stores = stores;
        this.audit = audit;
    }

    @TenantTransactional(readOnly = true)
    public List<Store> list(boolean includeArchived) {
        return stores.list(TenantContextHolder.require().tenantId(), includeArchived);
    }

    @TenantTransactional(readOnly = true)
    public Store get(UUID id) {
        return stores.findById(TenantContextHolder.require().tenantId(), id, false)
                .orElseThrow(ResourceNotFoundException::new);
    }

    public Store create(Store.Draft draft) {
        TenantContext ctx = TenantContextHolder.require();
        Store created;
        try {
            created = stores.insert(ctx.tenantId(), normalize(draft));
        } catch (DuplicateKeyException duplicate) {
            throw duplicateName();
        }
        record(ctx, "STORE_CREATED", created.id(), Map.of("province", created.province().name()));
        return created;
    }

    public Store update(UUID id, Store.Changes changes) {
        TenantContext ctx = TenantContextHolder.require();
        Store current = stores.findById(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
        if (Store.ARCHIVED.equals(current.status())) {
            throw new ConflictException(ErrorCodes.STORE_ARCHIVED, "La sucursal está archivada y no puede modificarse.");
        }
        Store.Draft next = normalize(new Store.Draft(
                changes.name() != null ? changes.name() : current.name(),
                changes.addressLine() != null ? changes.addressLine() : current.addressLine(),
                changes.city() != null ? changes.city() : current.city(),
                changes.province() != null ? changes.province() : current.province(),
                changes.pickupNotes() != null ? changes.pickupNotes() : current.pickupNotes()));
        List<String> changed = new ArrayList<>();
        if (!next.name().equals(current.name())) changed.add("name");
        if (!next.addressLine().equals(current.addressLine())) changed.add("address_line");
        if (!next.city().equals(current.city())) changed.add("city");
        if (next.province() != current.province()) changed.add("province");
        if (!Objects.equals(next.pickupNotes(), current.pickupNotes())) changed.add("pickup_notes");
        if (changed.isEmpty()) {
            return current;
        }
        Store updated;
        try {
            updated = stores.update(ctx.tenantId(), id, next);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateName();
        }
        record(ctx, "STORE_UPDATED", id, Map.of("changed_fields", changed));
        return updated;
    }

    /** Archivado logico, idempotente. Libera el nombre para otra sucursal activa. */
    public void archive(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        Store current = stores.findById(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
        if (Store.ARCHIVED.equals(current.status())) {
            return;
        }
        stores.archive(ctx.tenantId(), id);
        record(ctx, "STORE_ARCHIVED", id, Map.of());
    }

    private void record(TenantContext ctx, String action, UUID id, Map<String, Object> metadata) {
        audit.record(AuditEvent.of(action, AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "store", id, metadata));
    }

    private static ConflictException duplicateName() {
        return new ConflictException(ErrorCodes.STORE_DUPLICATE, "Ya existe una sucursal activa con ese nombre.");
    }

    private static Store.Draft normalize(Store.Draft draft) {
        String notes = draft.pickupNotes() == null || draft.pickupNotes().isBlank() ? null : draft.pickupNotes().strip();
        return new Store.Draft(draft.name().strip(), draft.addressLine().strip(), draft.city().strip(), draft.province(),
                notes);
    }
}
