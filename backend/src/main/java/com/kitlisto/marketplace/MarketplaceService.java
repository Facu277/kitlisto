package com.kitlisto.marketplace;

import com.kitlisto.shared.BusinessTime;
import com.kitlisto.marketplace.MarketplaceModels.InstitutionResult;
import com.kitlisto.marketplace.MarketplaceModels.ListDetail;
import com.kitlisto.marketplace.MarketplaceModels.ListResult;
import com.kitlisto.marketplace.MarketplaceModels.OfferDetail;
import com.kitlisto.marketplace.MarketplaceModels.OfferFilter;
import com.kitlisto.marketplace.MarketplaceModels.OfferSearch;
import com.kitlisto.marketplace.MarketplaceModels.OrderableOffer;
import com.kitlisto.marketplace.MarketplaceRepository.VisibleOffer;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.MarketplaceTransactional;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/** Casos de uso del portal publico. Todo es lectura anonima en modo marketplace; lo no visible responde 404. */
@Service
@MarketplaceTransactional
public class MarketplaceService {

    /** Las vigencias se evaluan en la hora de Argentina (igual que en offers). */
    static final ZoneId ZONE = BusinessTime.ZONE;
    /** Tope de ofertas por lista en una respuesta. */
    static final int MAX_OFFERS = 100;

    private final MarketplaceRepository repository;
    private final Clock clock;

    MarketplaceService(MarketplaceRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public PageResult<InstitutionResult> institutions(String query, int page, int size) {
        LocalDate today = today();
        String pattern = query == null || query.isBlank() ? null : "%" + escapeLike(query.strip()) + "%";
        return PageResult.of(repository.institutions(pattern, today, size, (long) page * size), page, size,
                repository.countInstitutions(pattern, today));
    }

    public List<ListResult> lists(String institutionSlug) {
        return repository.lists(institutionSlug, today());
    }

    public ListDetail list(UUID versionId) {
        ListResult list = repository.list(versionId, today()).orElseThrow(ResourceNotFoundException::new);
        return new ListDetail(list, repository.items(versionId));
    }

    public OfferSearch offers(UUID versionId, OfferFilter filter) {
        LocalDate today = today();
        ListResult list = repository.list(versionId, today).orElseThrow(ResourceNotFoundException::new);
        return new OfferSearch(list, repository.offers(versionId, filter, today, MAX_OFFERS),
                repository.facets(versionId, today));
    }

    public OfferDetail offer(UUID id) {
        return orderable(id).detail();
    }

    /** Oferta visible con el tenant vendedor (para crear pedidos). 404 si no es visible en el portal. */
    public OrderableOffer orderable(UUID id) {
        LocalDate today = today();
        VisibleOffer offer = repository.offer(id, today).orElseThrow(ResourceNotFoundException::new);
        ListResult list = repository.list(offer.versionId(), today).orElseThrow(ResourceNotFoundException::new);
        return new OrderableOffer(offer.sellerTenantId(), new OfferDetail(offer.card(), offer.description(),
                offer.validFrom(), offer.publishedAt(), list, repository.stores(id),
                repository.offerItems(id, offer.versionId())));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE));
    }

    /** Escapa los comodines de LIKE (el texto del usuario nunca actua como patron). */
    static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
