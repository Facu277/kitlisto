package com.kitlisto.schoollists;

import com.kitlisto.academics.AcademicStructureService;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.schoollists.SchoolListModels.ListVersion;
import com.kitlisto.schoollists.SchoolListModels.NewItem;
import com.kitlisto.schoollists.SchoolListModels.SchoolListDetail;
import com.kitlisto.schoollists.SchoolListModels.SchoolListSummary;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantDirectory;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.kitlisto.schoollists.SchoolListModels.ACTIVE;
import static com.kitlisto.schoollists.SchoolListModels.ARCHIVED;
import static com.kitlisto.schoollists.SchoolListModels.DRAFT;
import static com.kitlisto.schoollists.SchoolListModels.PUBLISHED;

/**
 * Casos de uso de la institucion activa sobre sus listas. Toda operacion que cambia una lista la bloquea primero
 * (SELECT ... FOR UPDATE): guardar, publicar, crear version y archivar quedan serializados por lista. La auditoria
 * registra numeros de version y cantidad de items, nunca los textos de los articulos.
 */
@Service
@TenantTransactional
public class SchoolListService {

    private static final List<String> DRAFT_STATES = List.of(DRAFT, "SUBMITTED");

    private final SchoolListRepository lists;
    private final AcademicStructureService academics;
    private final TenantDirectory tenants;
    private final AuditLog audit;

    SchoolListService(SchoolListRepository lists, AcademicStructureService academics, TenantDirectory tenants,
                      AuditLog audit) {
        this.lists = lists;
        this.academics = academics;
        this.tenants = tenants;
        this.audit = audit;
    }

    /** Crea la lista con un borrador v1 vacio. */
    public SchoolListDetail create(UUID academicYearId, UUID gradeId, String division) {
        TenantContext ctx = TenantContextHolder.require();
        academics.findYear(academicYearId).orElseThrow(ResourceNotFoundException::new);
        academics.findGrade(gradeId).orElseThrow(ResourceNotFoundException::new);
        UUID listId;
        try {
            listId = lists.insertList(ctx.tenantId(), academicYearId, gradeId, blankToNull(division));
        } catch (DuplicateKeyException duplicate) {
            throw new ConflictException(ErrorCodes.LIST_DUPLICATE,
                    "Ya existe una lista para ese ciclo, sala o grado y división.");
        }
        lists.insertVersion(ctx.tenantId(), listId, 1);
        record(ctx, "SCHOOL_LIST_CREATED", listId, Map.of("version_number", 1));
        return detail(ctx, listId);
    }

    @TenantTransactional(readOnly = true)
    public PageResult<SchoolListSummary> list(boolean includeArchived, int page, int size) {
        TenantContext ctx = TenantContextHolder.require();
        long total = lists.countLists(ctx.tenantId(), includeArchived);
        return PageResult.of(lists.listSummaries(ctx.tenantId(), includeArchived, size, (long) page * size), page, size, total);
    }

    @TenantTransactional(readOnly = true)
    public SchoolListDetail get(UUID listId) {
        return detail(TenantContextHolder.require(), listId);
    }

    @TenantTransactional(readOnly = true)
    public ListVersion getVersion(UUID listId, int number) {
        TenantContext ctx = TenantContextHolder.require();
        lists.findSummary(ctx.tenantId(), listId).orElseThrow(ResourceNotFoundException::new);
        ListVersion version = lists.findVersionByNumber(ctx.tenantId(), listId, number)
                .orElseThrow(ResourceNotFoundException::new);
        return withItems(ctx, version);
    }

    /**
     * Reemplaza todos los articulos del borrador. {@code expectedRevision} debe coincidir con la revision actual
     * (si otro guardado ocurrio antes, 409 REVISION_CONFLICT y nada cambia).
     */
    public ListVersion replaceDraftItems(UUID listId, int expectedRevision, List<NewItem> items) {
        TenantContext ctx = TenantContextHolder.require();
        requireActive(lockList(ctx, listId));
        ListVersion draft = requireDraft(ctx, listId);
        if (!lists.bumpRevision(ctx.tenantId(), draft.id(), expectedRevision)) {
            throw revisionConflict();
        }
        lists.replaceItems(ctx.tenantId(), draft.id(), items.stream().map(SchoolListService::normalize).toList());
        record(ctx, "SCHOOL_LIST_DRAFT_UPDATED", listId,
                Map.of("version_number", draft.number(), "item_count", items.size()));
        return withItems(ctx, lists.findVersionByNumber(ctx.tenantId(), listId, draft.number()).orElseThrow());
    }

    /**
     * Publica el borrador. Exige institucion VERIFIED, al menos un articulo y la revision que el usuario vio.
     * La version vigente anterior pasa a SUPERSEDED (se conserva intacta).
     */
    public SchoolListDetail publish(UUID listId, int expectedRevision) {
        TenantContext ctx = TenantContextHolder.require();
        requireActive(lockList(ctx, listId));
        ListVersion draft = requireDraft(ctx, listId);
        if (draft.revision() != expectedRevision) {
            throw revisionConflict();
        }
        int itemCount = lists.countItems(ctx.tenantId(), draft.id());
        if (itemCount == 0) {
            throw new ConflictException(ErrorCodes.DRAFT_EMPTY, "La lista no tiene artículos para publicar.");
        }
        if (!tenants.isActiveTenantVerified()) {
            throw new ConflictException(ErrorCodes.INSTITUTION_NOT_VERIFIED,
                    "La institución debe estar verificada para publicar listas.");
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("version_number", draft.number());
        metadata.put("item_count", itemCount);
        lists.findVersionByStatus(ctx.tenantId(), listId, List.of(PUBLISHED)).ifPresent(previous -> {
            lists.supersede(ctx.tenantId(), previous.id());
            metadata.put("superseded_version", previous.number());
        });
        lists.publish(ctx.tenantId(), draft.id(), ctx.userId());
        record(ctx, "SCHOOL_LIST_PUBLISHED", listId, metadata);
        return detail(ctx, listId);
    }

    /** Crea un borrador nuevo a partir de la version vigente (copia sus articulos). */
    public SchoolListDetail newVersion(UUID listId) {
        TenantContext ctx = TenantContextHolder.require();
        requireActive(lockList(ctx, listId));
        if (lists.findVersionByStatus(ctx.tenantId(), listId, DRAFT_STATES).isPresent()) {
            throw new ConflictException(ErrorCodes.DRAFT_EXISTS, "La lista ya tiene un borrador en edición.");
        }
        ListVersion published = lists.findVersionByStatus(ctx.tenantId(), listId, List.of(PUBLISHED))
                .orElseThrow(() -> new ConflictException(ErrorCodes.NOTHING_PUBLISHED,
                        "La lista no tiene una versión publicada."));
        int number = lists.nextVersionNumber(ctx.tenantId(), listId);
        UUID draftId = lists.insertVersion(ctx.tenantId(), listId, number);
        lists.copyItems(ctx.tenantId(), published.id(), draftId);
        record(ctx, "SCHOOL_LIST_VERSION_CREATED", listId,
                Map.of("version_number", number, "based_on_version", published.number()));
        return detail(ctx, listId);
    }

    /** Archiva la lista (idempotente). Deja de verse para las librerias; sus versiones se conservan. */
    public void archive(UUID listId) {
        TenantContext ctx = TenantContextHolder.require();
        if (ARCHIVED.equals(lockList(ctx, listId))) {
            return;
        }
        lists.archiveList(ctx.tenantId(), listId);
        record(ctx, "SCHOOL_LIST_ARCHIVED", listId, Map.of());
    }

    private String lockList(TenantContext ctx, UUID listId) {
        return lists.lockList(ctx.tenantId(), listId).orElseThrow(ResourceNotFoundException::new);
    }

    private static void requireActive(String status) {
        if (!ACTIVE.equals(status)) {
            throw new ConflictException(ErrorCodes.LIST_NOT_ACTIVE, "La lista no está activa y no puede modificarse.");
        }
    }

    private ListVersion requireDraft(TenantContext ctx, UUID listId) {
        return lists.findVersionByStatus(ctx.tenantId(), listId, List.of(DRAFT))
                .orElseThrow(() -> new ConflictException(ErrorCodes.DRAFT_NOT_FOUND,
                        "La lista no tiene un borrador en edición."));
    }

    private SchoolListDetail detail(TenantContext ctx, UUID listId) {
        SchoolListSummary summary = lists.findSummary(ctx.tenantId(), listId).orElseThrow(ResourceNotFoundException::new);
        ListVersion draft = lists.findVersionByStatus(ctx.tenantId(), listId, DRAFT_STATES)
                .map(v -> withItems(ctx, v)).orElse(null);
        ListVersion published = lists.findVersionByStatus(ctx.tenantId(), listId, List.of(PUBLISHED))
                .map(v -> withItems(ctx, v)).orElse(null);
        return new SchoolListDetail(summary, draft, published, lists.versions(ctx.tenantId(), listId));
    }

    private ListVersion withItems(TenantContext ctx, ListVersion version) {
        return new ListVersion(version.id(), version.number(), version.status(), version.revision(),
                version.publishedAt(), lists.items(ctx.tenantId(), version.id()));
    }

    private void record(TenantContext ctx, String action, UUID listId, Map<String, Object> metadata) {
        audit.record(AuditEvent.of(action, AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "school_list", listId,
                metadata));
    }

    private static ConflictException revisionConflict() {
        return new ConflictException(ErrorCodes.REVISION_CONFLICT,
                "La lista cambió desde la última vez que la cargaste. Recargá y volvé a intentar.");
    }

    private static NewItem normalize(NewItem item) {
        return new NewItem(item.category(), item.description().strip(), item.quantity(), item.mandatory(),
                blankToNull(item.notes()));
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
