package com.kitlisto.offers;

import com.kitlisto.shared.BusinessTime;
import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.catalog.ProductLookup;
import com.kitlisto.catalog.ProductLookup.ProductSummary;
import com.kitlisto.mappings.MappingModels.ItemMapping;
import com.kitlisto.mappings.MappingModels.VersionMapping;
import com.kitlisto.mappings.MappingService;
import com.kitlisto.offers.OfferModels.Deposit;
import com.kitlisto.offers.OfferModels.DepositType;
import com.kitlisto.offers.OfferModels.ItemView;
import com.kitlisto.offers.OfferModels.Line;
import com.kitlisto.offers.OfferModels.Offer;
import com.kitlisto.offers.OfferModels.PlanUsage;
import com.kitlisto.offers.OfferModels.OfferDetail;
import com.kitlisto.offers.OfferModels.OfferSummary;
import com.kitlisto.offers.OfferModels.Readiness;
import com.kitlisto.offers.OfferModels.Settings;
import com.kitlisto.offers.OfferModels.Substitute;
import com.kitlisto.schoollists.PublishedListService;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.stores.Store;
import com.kitlisto.stores.StoreService;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantDirectory;
import com.kitlisto.tenancy.TenantPlan;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Casos de uso de ofertas. 4a: borradores. 4b: publicar (congela el kit), pausar, archivar (definitivo), stock manual
 * y fecha de fin. El estado de las ofertas publicadas depende tambien de la lista (version nueva u oculta: pausa
 * automatica) y de la fecha (vencida): se reconcilia y se guarda cada vez que la libreria lee o actua sobre ellas. La version de lista debe ser visible para la libreria (si deja de serlo,
 * la oferta se sigue leyendo pero no se puede editar su kit). Cada linea usa el principal o un sustituto activo de
 * las equivalencias del articulo; las sucursales deben ser propias y activas. Las ediciones usan control de
 * concurrencia por {@code revision}. Los textos nunca van a la auditoria.
 */
@Service
@TenantTransactional
public class OfferService {

    /** Las fechas de vigencia se interpretan en la hora de Argentina (decision de producto de presentacion). */
    static final ZoneId ZONE = BusinessTime.ZONE;

    private final OfferRepository offers;
    private final MappingService mappings;
    private final PublishedListService publishedLists;
    private final ProductLookup products;
    private final StoreService stores;
    private final AuditLog audit;
    private final Clock clock;
    private final TenantDirectory tenants;

    OfferService(OfferRepository offers, MappingService mappings, PublishedListService publishedLists,
                 ProductLookup products, StoreService stores, AuditLog audit, Clock clock, TenantDirectory tenants) {
        this.tenants = tenants;
        this.offers = offers;
        this.mappings = mappings;
        this.publishedLists = publishedLists;
        this.products = products;
        this.stores = stores;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- lectura

    /** Lista con estados al dia: antes reconcilia las ofertas publicadas cuyo estado cambio (no es solo lectura). */
    public PageResult<OfferSummary> list(String status, UUID listVersionId, int page, int size) {
        TenantContext ctx = TenantContextHolder.require();
        Map<UUID, Optional<Boolean>> listState = new HashMap<>();
        LocalDate today = today();
        for (Offer live : offers.live(ctx.tenantId())) {
            Target target = target(live, listState.computeIfAbsent(live.listVersionId(), this::listCurrent), today);
            if (target.differsFrom(live)) {
                reconcile(ctx, locked(ctx, live.id()));
            }
        }
        long total = offers.count(ctx.tenantId(), status, listVersionId);
        Map<UUID, Optional<PublishedListSummary>> lists = new HashMap<>();
        List<OfferSummary> items = offers.list(ctx.tenantId(), status, listVersionId, size, (long) page * size).stream()
                .map(o -> new OfferSummary(o, lists.computeIfAbsent(o.listVersionId(), this::listSummary).orElse(null),
                        offers.countLines(ctx.tenantId(), o.id())))
                .toList();
        return PageResult.of(items, page, size, total);
    }

    public OfferDetail get(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        Offer offer = offers.findById(ctx.tenantId(), id, false).orElseThrow(ResourceNotFoundException::new);
        if (target(offer, listCurrent(offer.listVersionId()), today()).differsFrom(offer)) {
            offer = reconcile(ctx, locked(ctx, id));
        }
        return detail(ctx, offer);
    }

    // ---------------------------------------------------------------- escritura

    /** Crea un borrador sobre la version vigente; con {@code fromMappings} precarga el principal de cada articulo. */
    public OfferDetail create(UUID listVersionId, String title, boolean fromMappings) {
        TenantContext ctx = TenantContextHolder.require();
        VersionMapping mapping = mappings.find(listVersionId).orElseThrow(ResourceNotFoundException::new);
        if (!mapping.current()) {
            throw new ConflictException(ErrorCodes.LIST_VERSION_NOT_CURRENT,
                    "La lista tiene una versión más nueva: creá la oferta sobre la versión vigente.");
        }
        Offer offer = offers.insert(ctx.tenantId(), listVersionId, title.strip());
        int lines = 0;
        if (fromMappings) {
            List<Line> prefill = new ArrayList<>();
            for (ItemMapping item : mapping.items()) {
                if (item.primary() != null && item.primary().active()) {
                    prefill.add(new Line(item.position(), item.primary().id(), item.quantity()));
                }
            }
            offers.replaceLines(ctx.tenantId(), offer, prefill);
            lines = prefill.size();
        }
        audit.record(AuditEvent.of("OFFER_CREATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "offer",
                offer.id(), Map.of("list_version_id", listVersionId.toString(), "lines", lines)));
        return detail(ctx, offer);
    }

    /** Reemplaza los datos comerciales (titulo, precio, vigencia, sucursales y cobro). */
    public OfferDetail updateSettings(UUID id, int expectedRevision, Settings settings) {
        TenantContext ctx = TenantContextHolder.require();
        Offer current = editable(ctx, id, expectedRevision);
        Settings s = normalize(settings);
        validateDeposit(s.deposit(), s.price());
        if (s.payOnline() && !tenants.plan(ctx.tenantId()).onlinePayments()) {
            throw new ConflictException(ErrorCodes.PLAN_FEATURE_UNAVAILABLE,
                    "El pago online está disponible en el plan PRO. Elegí pago en el local o seña.");
        }
        if (s.validFrom() != null && s.validUntil() != null && s.validUntil().isBefore(s.validFrom())) {
            throw invalid("La fecha de fin de la vigencia no puede ser anterior a la de inicio.");
        }
        List<UUID> storeIds = s.storeIds();
        if (new HashSet<>(storeIds).size() != storeIds.size()) {
            throw invalid("Una sucursal no puede repetirse.");
        }
        Set<UUID> active = stores.list(false).stream().map(Store::id).collect(Collectors.toSet());
        if (!active.containsAll(storeIds)) {
            throw invalid("Alguna sucursal no existe o está archivada.");
        }
        Offer updated = offers.updateSettings(ctx.tenantId(), current.id(), s);
        offers.replaceStores(ctx.tenantId(), current.id(), storeIds);
        audit.record(AuditEvent.of("OFFER_UPDATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "offer",
                current.id(), Map.of("section", "settings", "revision", updated.revision())));
        return detail(ctx, updated);
    }

    /** Reemplaza todas las lineas del kit. */
    public OfferDetail replaceItems(UUID id, int expectedRevision, List<Line> lines) {
        TenantContext ctx = TenantContextHolder.require();
        Offer current = editable(ctx, id, expectedRevision);
        if (lines.size() > OfferModels.MAX_LINES) {
            throw invalid("El kit admite hasta " + OfferModels.MAX_LINES + " líneas.");
        }
        VersionMapping mapping = visibleMapping(current.listVersionId())
                .orElseThrow(() -> new ConflictException(ErrorCodes.LIST_NOT_AVAILABLE,
                        "La lista ya no está disponible: no se puede modificar el kit."));
        Map<Integer, ItemMapping> items = mapping.items().stream()
                .collect(Collectors.toMap(ItemMapping::position, i -> i));
        Set<Integer> seen = new HashSet<>();
        for (Line line : lines) {
            if (!seen.add(line.position())) {
                throw invalid("Un artículo no puede aparecer en más de una línea.");
            }
            ItemMapping item = items.get(line.position());
            if (item == null) {
                throw invalid("Alguna línea no corresponde a un artículo de la lista.");
            }
            if (options(item).stream().noneMatch(p -> p.id().equals(line.productId()))) {
                throw invalid("Cada línea debe usar el producto principal o un sustituto activo de las equivalencias.");
            }
        }
        List<Line> sorted = lines.stream().sorted((a, b) -> Integer.compare(a.position(), b.position())).toList();
        offers.replaceLines(ctx.tenantId(), current, sorted);
        Offer updated = offers.bumpRevision(ctx.tenantId(), current.id());
        audit.record(AuditEvent.of("OFFER_UPDATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "offer",
                current.id(), Map.of("section", "items", "lines", sorted.size(), "revision", updated.revision())));
        return detail(ctx, updated);
    }

    // ---------------------------------------------------------------- ciclo de vida (4b)

    /** Publica un borrador o una oferta pausada completa: congela los productos del kit. Sin stock queda OUT_OF_STOCK. */
    public OfferDetail publish(UUID id, int expectedRevision) {
        TenantContext ctx = TenantContextHolder.require();
        Offer current = reconcile(ctx, locked(ctx, id));
        if (!current.editable()) {
            throw transition("Solo se publican ofertas en borrador o pausadas.");
        }
        checkRevision(current, expectedRevision);
        Readiness readiness = detail(ctx, current).readiness();
        if (!readiness.ready()) {
            throw new ConflictException(ErrorCodes.OFFER_NOT_READY, "A la oferta le faltan datos para publicarse.",
                    Map.of("missing", readiness.missing()));
        }
        requireRoomForAnotherVisibleOffer(ctx);
        List<Line> lines = offers.lines(ctx.tenantId(), current.id());
        // Sustitutos: las otras opciones activas del articulo (la lista es visible: la oferta esta completa).
        Map<Integer, List<Substitute>> substitutes = new HashMap<>();
        Map<Integer, ItemMapping> items = visibleMapping(current.listVersionId()).map(VersionMapping::items)
                .orElse(List.of()).stream().collect(Collectors.toMap(ItemMapping::position, i -> i));
        for (Line line : lines) {
            ItemMapping item = items.get(line.position());
            if (item != null) {
                substitutes.put(line.position(), options(item).stream().filter(o -> !o.id().equals(line.productId()))
                        .map(o -> new Substitute(o.name(), o.brand())).toList());
            }
        }
        offers.replaceLines(ctx.tenantId(), current, lines,
                products.findByIds(lines.stream().map(Line::productId).toList()), substitutes);
        String status = current.availableKits() > 0 ? OfferModels.PUBLISHED : OfferModels.OUT_OF_STOCK;
        Offer published = offers.changeStatus(ctx.tenantId(), current.id(), status, null, clock.instant());
        audit.record(AuditEvent.of("OFFER_PUBLISHED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "offer",
                current.id(), Map.of("status", status, "lines", lines.size(), "revision", published.revision())));
        return detail(ctx, published);
    }

    /** Pausa manual de una oferta publicada, sin stock o vencida. Pausada, vuelve a editarse. */
    public OfferDetail pause(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        Offer current = reconcile(ctx, locked(ctx, id));
        if (!current.live()) {
            throw transition("Solo se pausan ofertas publicadas, sin stock o vencidas.");
        }
        Offer paused = offers.changeStatus(ctx.tenantId(), current.id(), OfferModels.PAUSED, OfferModels.PAUSED_MANUAL,
                null);
        audit.record(AuditEvent.of("OFFER_PAUSED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "offer",
                current.id(), Map.of("from", current.status(), "revision", paused.revision())));
        return detail(ctx, paused);
    }

    /** Archiva la oferta (definitivo). */
    public OfferDetail archive(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        Offer current = locked(ctx, id);
        if (OfferModels.ARCHIVED.equals(current.status())) {
            throw transition("La oferta ya está archivada.");
        }
        Offer archived = offers.changeStatus(ctx.tenantId(), current.id(), OfferModels.ARCHIVED, null, null);
        audit.record(AuditEvent.of("OFFER_ARCHIVED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "offer",
                current.id(), Map.of("from", current.status(), "revision", archived.revision())));
        return detail(ctx, archived);
    }

    /**
     * Fija el stock de kits. {@code expected} es el valor que vio quien edita: si cambio (otro ajuste o, desde la
     * Fase 5, una reserva), 409 STOCK_CHANGED. Publicada pasa a sin stock con 0 y vuelve con stock.
     */
    public OfferDetail adjustStock(UUID id, int expected, int availableKits) {
        TenantContext ctx = TenantContextHolder.require();
        if (availableKits < 0 || availableKits > OfferModels.MAX_STOCK) {
            throw invalid("El stock debe ser un número entero entre 0 y " + OfferModels.MAX_STOCK + ".");
        }
        Offer current = reconcile(ctx, locked(ctx, id));
        if (OfferModels.ARCHIVED.equals(current.status())) {
            throw transition("No se puede cambiar el stock de una oferta archivada.");
        }
        if (current.availableKits() != expected) {
            throw new ConflictException(ErrorCodes.STOCK_CHANGED,
                    "El stock cambió desde que lo viste. Recargá la oferta para ver el valor actual.");
        }
        String status = current.status();
        if (OfferModels.PUBLISHED.equals(status) || OfferModels.OUT_OF_STOCK.equals(status)) {
            status = availableKits > 0 ? OfferModels.PUBLISHED : OfferModels.OUT_OF_STOCK;
        }
        Offer updated = offers.updateStock(ctx.tenantId(), current.id(), availableKits, status);
        audit.record(AuditEvent.of("OFFER_STOCK_ADJUSTED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(), "offer",
                current.id(), Map.of("previous", current.availableKits(), "current", availableKits,
                        "status", status)));
        return detail(ctx, updated);
    }

    /** Cambia la fecha de fin de una oferta publicada, sin stock o vencida; extenderla reactiva una vencida. */
    public OfferDetail updateValidUntil(UUID id, LocalDate validUntil) {
        TenantContext ctx = TenantContextHolder.require();
        Offer current = reconcile(ctx, locked(ctx, id));
        if (!current.live()) {
            throw transition("La fecha de fin se cambia así solo en ofertas publicadas; en borrador o pausa, editá los datos.");
        }
        if (current.validFrom() != null && validUntil.isBefore(current.validFrom())) {
            throw invalid("La fecha de fin de la vigencia no puede ser anterior a la de inicio.");
        }
        String status;
        if (validUntil.isBefore(today())) {
            status = OfferModels.EXPIRED;
        } else {
            status = current.availableKits() > 0 ? OfferModels.PUBLISHED : OfferModels.OUT_OF_STOCK;
            if (OfferModels.EXPIRED.equals(current.status())) {
                requireRoomForAnotherVisibleOffer(ctx); // reactivar una vencida la vuelve a mostrar
            }
        }
        Offer updated = offers.updateValidUntil(ctx.tenantId(), current.id(), validUntil, status);
        audit.record(AuditEvent.of("OFFER_VALIDITY_UPDATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "offer", current.id(), Map.of("from", current.status(), "status", status,
                        "revision", updated.revision())));
        return detail(ctx, updated);
    }

    // ---------------------------------------------------------------- plan (6c)

    /** Plan de la libreria activa y cuantas ofertas visibles (publicadas o sin stock) tiene. */
    public PlanUsage planUsage() {
        TenantContext ctx = TenantContextHolder.require();
        TenantPlan plan = tenants.plan(ctx.tenantId());
        return new PlanUsage(plan, offers.countVisible(ctx.tenantId()),
                plan.unlimited() ? null : plan.maxVisibleOffers());
    }

    /**
     * Con BASICO, 409 si ya hay tantas ofertas visibles como admite el plan. Toma el mismo candado por tenant que el
     * trigger de la base: dos publicaciones simultaneas no superan el limite.
     */
    private void requireRoomForAnotherVisibleOffer(TenantContext ctx) {
        TenantPlan plan = tenants.plan(ctx.tenantId());
        if (plan.unlimited()) {
            return;
        }
        offers.lockPlanLimit(ctx.tenantId());
        if (offers.countVisible(ctx.tenantId()) >= plan.maxVisibleOffers()) {
            throw new ConflictException(ErrorCodes.PLAN_LIMIT_REACHED, "El plan " + plan.name() + " admite hasta "
                    + plan.maxVisibleOffers() + " ofertas publicadas. Pausá o archivá otra para publicar esta.",
                    Map.of("limit", plan.maxVisibleOffers()));
        }
    }

    // ---------------------------------------------------------------- reglas internas

    /** Estado que corresponde a una oferta publicada segun su lista y la fecha. */
    private record Target(String status, String pausedReason) {

        boolean differsFrom(Offer offer) {
            return !status.equals(offer.status()) || !java.util.Objects.equals(pausedReason, offer.pausedReason());
        }
    }

    /**
     * Para ofertas publicadas, sin stock o vencidas: lista oculta o con version nueva = pausa automatica; fecha de fin
     * pasada = vencida; si no, publicada o sin stock segun el stock. Las demas conservan su estado.
     */
    private static Target target(Offer offer, Optional<Boolean> listCurrent, LocalDate today) {
        if (!offer.live()) {
            return new Target(offer.status(), offer.pausedReason());
        }
        if (listCurrent.isEmpty()) {
            return new Target(OfferModels.PAUSED, OfferModels.PAUSED_LIST_UNAVAILABLE);
        }
        if (!listCurrent.get()) {
            return new Target(OfferModels.PAUSED, OfferModels.PAUSED_LIST_CHANGED);
        }
        if (offer.validUntil() != null && offer.validUntil().isBefore(today)) {
            return new Target(OfferModels.EXPIRED, null);
        }
        return new Target(offer.availableKits() > 0 ? OfferModels.PUBLISHED : OfferModels.OUT_OF_STOCK, null);
    }

    /** Guarda el estado que corresponde (oferta ya bloqueada) y lo audita como accion del sistema. */
    private Offer reconcile(TenantContext ctx, Offer offer) {
        Target target = target(offer, listCurrent(offer.listVersionId()), today());
        if (!target.differsFrom(offer)) {
            return offer;
        }
        Offer updated = offers.changeStatus(ctx.tenantId(), offer.id(), target.status(), target.pausedReason(), null);
        String action = switch (target.status()) {
            case OfferModels.PAUSED -> "OFFER_AUTO_PAUSED";
            case OfferModels.EXPIRED -> "OFFER_EXPIRED";
            default -> "OFFER_STATUS_SYNCED";
        };
        Map<String, Object> metadata = new HashMap<>(Map.of("from", offer.status(), "status", target.status()));
        if (target.pausedReason() != null) {
            metadata.put("reason", target.pausedReason());
        }
        audit.record(AuditEvent.of(action, AuditOutcome.SUCCESS, ActorType.SYSTEM, ctx.tenantId(), null, "offer",
                offer.id(), metadata));
        return updated;
    }

    /** Vacio si la version no es visible; si no, si es la vigente. */
    private Optional<Boolean> listCurrent(UUID versionId) {
        return publishedLists.find(versionId).map(d -> d.current());
    }

    private Offer locked(TenantContext ctx, UUID id) {
        return offers.findById(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE));
    }

    private static ConflictException transition(String message) {
        return new ConflictException(ErrorCodes.INVALID_OFFER_TRANSITION, message);
    }

    private static void checkRevision(Offer current, int expectedRevision) {
        if (current.revision() != expectedRevision) {
            throw new ConflictException(ErrorCodes.REVISION_CONFLICT,
                    "La oferta cambió desde que la abriste. Recargala para ver la versión actual.");
        }
    }

    private Offer editable(TenantContext ctx, UUID id, int expectedRevision) {
        Offer current = reconcile(ctx, locked(ctx, id));
        if (!current.editable()) {
            throw new ConflictException(ErrorCodes.OFFER_NOT_EDITABLE,
                    "Solo se editan ofertas en borrador o pausadas. Pausá la oferta para cambiar el kit o el precio.");
        }
        checkRevision(current, expectedRevision);
        return current;
    }

    private static Settings normalize(Settings s) {
        String description = s.description() == null || s.description().isBlank() ? null : s.description().strip();
        BigDecimal price = s.price() == null ? null : s.price().setScale(2, RoundingMode.UNNECESSARY);
        Deposit deposit = s.deposit() == null ? null
                : new Deposit(s.deposit().type(), s.deposit().value() == null ? null
                        : s.deposit().value().setScale(2, RoundingMode.UNNECESSARY));
        return new Settings(s.title().strip(), description, price, s.validFrom(), s.validUntil(),
                s.storeIds() == null ? List.of() : s.storeIds(), s.payAtStore(), deposit, s.payOnline());
    }

    private static void validateDeposit(Deposit deposit, BigDecimal price) {
        if (deposit == null) {
            return;
        }
        if (deposit.type() == null || deposit.value() == null) {
            throw invalid("La seña necesita tipo (monto fijo o porcentaje) y valor.");
        }
        if (deposit.type() == DepositType.PERCENT) {
            if (deposit.value().stripTrailingZeros().scale() > 0
                    || deposit.value().compareTo(BigDecimal.ONE) < 0 || deposit.value().compareTo(BigDecimal.valueOf(99)) > 0) {
                throw invalid("El porcentaje de seña debe ser un número entero entre 1 y 99.");
            }
        } else if (deposit.value().signum() <= 0 || (price != null && deposit.value().compareTo(price) >= 0)) {
            throw invalid("La seña fija debe ser mayor que cero y menor que el precio del kit.");
        }
    }

    private static InvalidRequestException invalid(String message) {
        return new InvalidRequestException(ErrorCodes.OFFER_INVALID, message);
    }

    /** Productos que puede usar una linea: principal y sustitutos activos. */
    private static List<ProductSummary> options(ItemMapping item) {
        List<ProductSummary> options = new ArrayList<>();
        if (item.primary() != null && item.primary().active()) {
            options.add(item.primary());
        }
        item.substitutes().stream().filter(ProductSummary::active).forEach(options::add);
        return options;
    }

    private Optional<VersionMapping> visibleMapping(UUID versionId) {
        return mappings.find(versionId);
    }

    private Optional<PublishedListSummary> listSummary(UUID versionId) {
        return publishedLists.find(versionId).map(d -> d.list());
    }

    private OfferDetail detail(TenantContext ctx, Offer offer) {
        List<Line> lines = offers.lines(ctx.tenantId(), offer.id());
        List<UUID> storeIds = offers.storeIds(ctx.tenantId(), offer.id());
        Map<UUID, ProductSummary> liveProducts = products.findByIds(lines.stream().map(Line::productId).toList());
        // Publicada (o archivada despues de publicarse): se muestra la copia congelada al publicar.
        Map<Integer, ProductSummary> frozen = offer.editable() ? Map.of()
                : offers.frozenProducts(ctx.tenantId(), offer.id(), offer.currency());
        Map<Integer, ProductSummary> productAt = new HashMap<>();
        lines.forEach(l -> {
            ProductSummary p = frozen.containsKey(l.position()) ? frozen.get(l.position()) : liveProducts.get(l.productId());
            if (p != null) {
                productAt.put(l.position(), p);
            }
        });
        Map<Integer, Line> byPosition = new LinkedHashMap<>();
        lines.forEach(l -> byPosition.put(l.position(), l));
        Optional<VersionMapping> mapping = visibleMapping(offer.listVersionId());

        List<String> missing = new ArrayList<>();
        List<ItemView> items = new ArrayList<>();
        int mandatoryMissing = 0;
        boolean unavailableProduct = false;
        if (mapping.isPresent()) {
            if (!mapping.get().current()) {
                missing.add("LIST_NOT_CURRENT");
            }
            for (ItemMapping item : mapping.get().items()) {
                Line line = byPosition.get(item.position());
                List<ProductSummary> options = options(item);
                ProductSummary product = line == null ? null : productAt.get(line.position());
                if (line == null && item.mandatory()) {
                    mandatoryMissing++;
                }
                if (product != null && options.stream().noneMatch(o -> o.id().equals(product.id()))) {
                    unavailableProduct = true;
                }
                items.add(new ItemView(item.position(), item.category(), item.description(), item.quantity(),
                        item.mandatory(), item.notes(), options, product, line == null ? null : line.quantity()));
            }
        } else {
            missing.add("LIST_UNAVAILABLE");
            for (Line line : lines) {
                items.add(new ItemView(line.position(), null, null, null, null, null, List.of(),
                        productAt.get(line.position()), line.quantity()));
            }
        }
        BigDecimal suggested = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        for (Line line : lines) {
            ProductSummary product = productAt.get(line.position());
            if (product != null) {
                suggested = suggested.add(product.price().multiply(BigDecimal.valueOf(line.quantity())));
            }
        }

        if (lines.isEmpty()) {
            missing.add("NO_ITEMS");
        }
        if (mandatoryMissing > 0) {
            missing.add("MANDATORY_ITEMS_MISSING");
        }
        if (unavailableProduct) {
            missing.add("PRODUCT_UNAVAILABLE");
        }
        if (offer.price() == null) {
            missing.add("PRICE_MISSING");
        } else if (offer.deposit() != null && offer.deposit().type() == DepositType.FIXED
                && offer.deposit().value().compareTo(offer.price()) >= 0) {
            missing.add("DEPOSIT_TOO_HIGH");
        }
        Set<UUID> activeStores = stores.list(false).stream().map(Store::id).collect(Collectors.toSet());
        if (storeIds.stream().noneMatch(activeStores::contains)) {
            missing.add("STORE_MISSING");
        }
        if (!offer.payAtStore() && offer.deposit() == null && !offer.payOnline()) {
            missing.add("PAYMENT_MISSING");
        }
        if (offer.payOnline() && !tenants.plan(ctx.tenantId()).onlinePayments()) {
            missing.add("ONLINE_NOT_IN_PLAN");
        }
        if (offer.validUntil() == null) {
            missing.add("VALIDITY_MISSING");
        } else if (offer.validUntil().isBefore(today())) {
            missing.add("VALIDITY_EXPIRED");
        }
        return new OfferDetail(offer, mapping.map(VersionMapping::list).orElse(null),
                mapping.map(VersionMapping::current).orElse(false), storeIds, items, suggested,
                new Readiness(missing.isEmpty(), List.copyOf(missing), mandatoryMissing), !frozen.isEmpty());
    }
}
