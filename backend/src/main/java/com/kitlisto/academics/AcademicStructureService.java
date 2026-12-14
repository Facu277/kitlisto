package com.kitlisto.academics;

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
import java.util.Optional;
import java.util.UUID;

/**
 * Casos de uso de la estructura academica de la institucion activa. El tenant sale del TenantContext. La auditoria
 * no lleva textos libres (solo anio, nivel y nombres de campos modificados).
 */
@Service
@TenantTransactional
public class AcademicStructureService {

    private final AcademicRepository repository;
    private final AuditLog audit;

    AcademicStructureService(AcademicRepository repository, AuditLog audit) {
        this.repository = repository;
        this.audit = audit;
    }

    @TenantTransactional(readOnly = true)
    public List<AcademicYear> listYears() {
        return repository.listYears(TenantContextHolder.require().tenantId());
    }

    public AcademicYear createYear(int year) {
        TenantContext ctx = TenantContextHolder.require();
        AcademicYear created;
        try {
            created = repository.insertYear(ctx.tenantId(), year);
        } catch (DuplicateKeyException duplicate) {
            throw new ConflictException(ErrorCodes.ACADEMIC_YEAR_DUPLICATE, "El ciclo lectivo ya existe.");
        }
        audit.record(AuditEvent.of("ACADEMIC_YEAR_CREATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "academic_year", created.id(), Map.of("year", created.year())));
        return created;
    }

    @TenantTransactional(readOnly = true)
    public List<Grade> listGrades() {
        return repository.listGrades(TenantContextHolder.require().tenantId());
    }

    public Grade createGrade(EducationLevel level, String name, int sortOrder) {
        TenantContext ctx = TenantContextHolder.require();
        Grade created;
        try {
            created = repository.insertGrade(ctx.tenantId(), level, name.strip(), sortOrder);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateGrade();
        }
        audit.record(AuditEvent.of("GRADE_CREATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "grade", created.id(), Map.of("level", level.name(), "sort_order", sortOrder)));
        return created;
    }

    /** Cambio parcial: un campo null no se modifica. El nivel es inmutable. */
    public Grade updateGrade(UUID id, String name, Integer sortOrder) {
        TenantContext ctx = TenantContextHolder.require();
        Grade current = repository.findGrade(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
        List<String> changed = new ArrayList<>();
        String newName = current.name();
        int newOrder = current.sortOrder();
        if (name != null && !name.strip().equals(current.name())) {
            newName = name.strip();
            changed.add("name");
        }
        if (sortOrder != null && sortOrder != current.sortOrder()) {
            newOrder = sortOrder;
            changed.add("sort_order");
        }
        if (changed.isEmpty()) {
            return current;
        }
        Grade updated;
        try {
            updated = repository.updateGrade(ctx.tenantId(), id, newName, newOrder);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateGrade();
        }
        audit.record(AuditEvent.of("GRADE_UPDATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "grade", id, Map.of("changed_fields", changed)));
        return updated;
    }

    /** Ciclo lectivo del tenant activo (para validar referencias desde otros modulos). */
    @TenantTransactional(readOnly = true)
    public Optional<AcademicYear> findYear(UUID id) {
        return repository.findYear(TenantContextHolder.require().tenantId(), id);
    }

    /** Grado del tenant activo (para validar referencias desde otros modulos). */
    @TenantTransactional(readOnly = true)
    public Optional<Grade> findGrade(UUID id) {
        return repository.findGrade(TenantContextHolder.require().tenantId(), id, false);
    }

    private static ConflictException duplicateGrade() {
        return new ConflictException(ErrorCodes.GRADE_DUPLICATE, "Ya existe una sala o grado con ese nombre en el nivel.");
    }
}
