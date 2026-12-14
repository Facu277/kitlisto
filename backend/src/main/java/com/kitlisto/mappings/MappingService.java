package com.kitlisto.mappings;

import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.catalog.ProductLookup;
import com.kitlisto.catalog.ProductLookup.ProductSummary;
import com.kitlisto.mappings.MappingModels.Coverage;
import com.kitlisto.mappings.MappingModels.ItemMapping;
import com.kitlisto.mappings.MappingModels.VersionMapping;
import com.kitlisto.schoollists.PublishedListService;
import com.kitlisto.schoollists.SchoolListModels.ListItem;
import com.kitlisto.schoollists.SchoolListModels.PublishedListDetail;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Casos de uso de equivalencias. La version debe ser visible para la libreria segun {@link PublishedListService}
 * (publicada o reemplazada, de una lista activa de una institucion verificada); si no, 404. Escribir exige la
 * version vigente. Los productos deben ser propios y estar activos al vincularlos; si se archivan despues, el
 * vinculo se conserva y se informa su estado.
 */
@Service
@TenantTransactional
public class MappingService {

    private final MappingRepository mappings;
    private final PublishedListService publishedLists;
    private final ProductLookup products;
    private final AuditLog audit;

    MappingService(MappingRepository mappings, PublishedListService publishedLists, ProductLookup products,
                   AuditLog audit) {
        this.mappings = mappings;
        this.publishedLists = publishedLists;
        this.products = products;
        this.audit = audit;
    }

    @TenantTransactional(readOnly = true)
    public VersionMapping get(UUID versionId) {
        return find(versionId).orElseThrow(ResourceNotFoundException::new);
    }

    /** Igual que {@link #get} pero vacio (sin excepcion) si la version no es visible para la libreria. */
    @TenantTransactional(readOnly = true)
    public Optional<VersionMapping> find(UUID versionId) {
        TenantContext ctx = TenantContextHolder.require();
        Optional<PublishedListDetail> visible = publishedLists.find(versionId);
        if (visible.isEmpty()) {
            return Optional.empty();
        }
        PublishedListDetail detail = visible.get();
        List<MappingRepository.Row> rows = mappings.findByVersion(ctx.tenantId(), versionId);
        Map<UUID, ProductSummary> found = products.findByIds(rows.stream().map(MappingRepository.Row::productId)
                .collect(Collectors.toSet()));
        Map<Integer, List<MappingRepository.Row>> byPosition = new HashMap<>();
        rows.forEach(r -> byPosition.computeIfAbsent(r.position(), k -> new ArrayList<>()).add(r));

        List<ItemMapping> items = new ArrayList<>();
        int mapped = 0;
        int mandatoryUnmapped = 0;
        for (ListItem item : detail.items()) {
            ProductSummary primary = null;
            List<ProductSummary> substitutes = new ArrayList<>();
            for (MappingRepository.Row row : byPosition.getOrDefault(item.position(), List.of())) {
                ProductSummary product = found.get(row.productId());
                if (product == null) {
                    continue;
                }
                if (MappingRepository.PRIMARY.equals(row.role())) {
                    primary = product;
                } else {
                    substitutes.add(product);
                }
            }
            ItemMapping mapping = toItem(item, primary, substitutes);
            items.add(mapping);
            if (mapping.mapped()) {
                mapped++;
            } else if (item.mandatory()) {
                mandatoryUnmapped++;
            }
        }
        return Optional.of(new VersionMapping(detail.list(), detail.current(),
                new Coverage(items.size(), mapped, mandatoryUnmapped), items));
    }

    /**
     * Reemplaza las equivalencias de un articulo. Sin principal ni sustitutos, las borra. No admite sustitutos sin
     * principal, mas de {@value MappingModels#MAX_SUBSTITUTES} sustitutos ni productos repetidos.
     */
    public ItemMapping replace(UUID versionId, int position, UUID primaryId, List<UUID> substituteIds) {
        TenantContext ctx = TenantContextHolder.require();
        List<UUID> substitutesRequested = substituteIds == null ? List.of() : substituteIds;
        PublishedListDetail detail = publishedLists.get(versionId);
        if (!detail.current()) {
            throw new ConflictException(ErrorCodes.LIST_VERSION_NOT_CURRENT,
                    "La versión fue reemplazada por una más nueva: sus equivalencias son de solo lectura.");
        }
        ListItem item = detail.items().stream().filter(i -> i.position() == position).findFirst()
                .orElseThrow(ResourceNotFoundException::new);
        if (primaryId == null && !substitutesRequested.isEmpty()) {
            throw new InvalidRequestException(ErrorCodes.MAPPING_INVALID,
                    "Elegí un producto principal antes de agregar sustitutos.");
        }
        if (substitutesRequested.size() > MappingModels.MAX_SUBSTITUTES) {
            throw new InvalidRequestException(ErrorCodes.MAPPING_INVALID,
                    "Se admiten hasta " + MappingModels.MAX_SUBSTITUTES + " sustitutos por artículo.");
        }
        List<UUID> all = new ArrayList<>();
        if (primaryId != null) {
            all.add(primaryId);
        }
        all.addAll(substitutesRequested);
        if (all.stream().anyMatch(Objects::isNull) || new HashSet<>(all).size() != all.size()) {
            throw new InvalidRequestException(ErrorCodes.MAPPING_INVALID,
                    "Un producto no puede repetirse en el mismo artículo.");
        }
        Map<UUID, ProductSummary> found = products.findByIds(all);
        for (UUID id : all) {
            ProductSummary product = found.get(id);
            if (product == null) {
                throw new InvalidRequestException(ErrorCodes.MAPPING_INVALID,
                        "Alguno de los productos no existe en tu catálogo.");
            }
            if (!product.active()) {
                throw new InvalidRequestException(ErrorCodes.MAPPING_INVALID,
                        "No se pueden vincular productos archivados.");
            }
        }

        mappings.deleteItem(ctx.tenantId(), versionId, position);
        try {
            if (primaryId != null) {
                mappings.insert(ctx.tenantId(), versionId, position, primaryId, MappingRepository.PRIMARY, 0);
            }
            for (int i = 0; i < substitutesRequested.size(); i++) {
                mappings.insert(ctx.tenantId(), versionId, position, substitutesRequested.get(i),
                        MappingRepository.SUBSTITUTE, i + 1);
            }
        } catch (DuplicateKeyException concurrent) {
            throw new ConflictException(ErrorCodes.MAPPING_CONFLICT,
                    "Otro cambio modificó este artículo al mismo tiempo. Recargá e intentá de nuevo.");
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("list_version_id", versionId.toString());
        metadata.put("item_position", position);
        metadata.put("has_primary", primaryId != null);
        metadata.put("substitutes", substitutesRequested.size());
        audit.record(AuditEvent.of("MAPPING_UPDATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "school_list_version", versionId, metadata));

        return toItem(item, primaryId == null ? null : found.get(primaryId),
                substitutesRequested.stream().map(found::get).toList());
    }

    private static ItemMapping toItem(ListItem item, ProductSummary primary, List<ProductSummary> substitutes) {
        return new ItemMapping(item.position(), item.category(), item.description(), item.quantity(), item.mandatory(),
                item.notes(), primary, List.copyOf(substitutes));
    }
}
