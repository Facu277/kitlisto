package com.kitlisto.offers;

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
import com.kitlisto.offers.OfferModels.OfferDetail;
import com.kitlisto.offers.OfferModels.OfferSummary;
import com.kitlisto.offers.OfferModels.Readiness;
import com.kitlisto.offers.OfferModels.Settings;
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
 * Casos de uso de ofertas (4a: borradores). La version de lista debe ser visible para la libreria (si deja de serlo,
 * la oferta se sigue leyendo pero no se puede editar su kit). Cada linea usa el principal o un sustituto activo de
 * las equivalencias del articulo; las sucursales deben ser propias y activas. Las ediciones usan control de
 * concurrencia por {@code revision}. Los textos nunca van a la auditoria.
 */
@Service
@TenantTransactional
public class OfferService {

    /** Las fechas de vigencia se interpretan en la hora de Argentina (decision de producto de presentacion). */
    static final ZoneId ZONE = ZoneId.of("America/Argentina/Jujuy");

    private final OfferRepository offers;
    private final MappingService mappings;
    private final PublishedListService publishedLists;
    private final ProductLookup products;
    private final StoreService stores;
    private final AuditLog audit;
    private final Clock clock;

    OfferService(OfferRepository offers, MappingService mappings, PublishedListService publishedLists,
                 ProductLookup products, StoreService stores, AuditLog audit, Clock clock) {
        this.offers = offers;
        this.mappings = mappings;
        this.publishedLists = publishedLists;
        this.products = products;
        this.stores = stores;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- lectura

    @TenantTransactional(readOnly = true)
    public PageResult<OfferSummary> list(String status, UUID listVersionId, int page, int size) {
        TenantContext ctx = TenantContextHolder.require();
        long total = offers.count(ctx.tenantId(), status, listVersionId);
        Map<UUID, Optional<PublishedListSummary>> lists = new HashMap<>();
        List<OfferSummary> items = offers.list(ctx.tenantId(), status, listVersionId, size, (long) page * size).stream()
                .map(o -> new OfferSummary(o, lists.computeIfAbsent(o.listVersionId(), this::listSummary).orElse(null),
                        offers.countLines(ctx.tenantId(), o.id())))
                .toList();
        return PageResult.of(items, page, size, total);
    }

    @TenantTransactional(readOnly = true)
    public OfferDetail get(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        Offer offer = offers.findById(ctx.tenantId(), id, false).orElseThrow(ResourceNotFoundException::new);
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

    // ---------------------------------------------------------------- reglas internas

    private Offer editable(TenantContext ctx, UUID id, int expectedRevision) {
        Offer current = offers.findById(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
        if (!OfferModels.DRAFT.equals(current.status())) {
            throw new ConflictException(ErrorCodes.OFFER_NOT_EDITABLE, "Solo se pueden editar ofertas en borrador.");
        }
        if (current.revision() != expectedRevision) {
            throw new ConflictException(ErrorCodes.REVISION_CONFLICT,
                    "La oferta cambió desde que la abriste. Recargala para ver la versión actual.");
        }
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
        Map<UUID, ProductSummary> lineProducts = products.findByIds(lines.stream().map(Line::productId).toList());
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
                ProductSummary product = line == null ? null : lineProducts.get(line.productId());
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
                        lineProducts.get(line.productId()), line.quantity()));
            }
        }
        BigDecimal suggested = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        for (Line line : lines) {
            ProductSummary product = lineProducts.get(line.productId());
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
        if (offer.validUntil() == null) {
            missing.add("VALIDITY_MISSING");
        } else if (offer.validUntil().isBefore(LocalDate.now(clock.withZone(ZONE)))) {
            missing.add("VALIDITY_EXPIRED");
        }
        return new OfferDetail(offer, mapping.map(VersionMapping::list).orElse(null),
                mapping.map(VersionMapping::current).orElse(false), storeIds, items, suggested,
                new Readiness(missing.isEmpty(), List.copyOf(missing), mandatoryMissing));
    }
}
