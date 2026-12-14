package com.kitlisto.marketplace.web;

import com.kitlisto.marketplace.MarketplaceModels.InstitutionResult;
import com.kitlisto.marketplace.MarketplaceModels.ListDetail;
import com.kitlisto.marketplace.MarketplaceModels.ListResult;
import com.kitlisto.marketplace.MarketplaceModels.OfferFilter;
import com.kitlisto.marketplace.MarketplaceModels.Payment;
import com.kitlisto.marketplace.MarketplaceService;
import com.kitlisto.marketplace.web.MarketplaceResponses.OfferDetailResponse;
import com.kitlisto.marketplace.web.MarketplaceResponses.OfferSearchResponse;
import com.kitlisto.shared.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Portal publico: solo GET, sin login (permitAll explicito). Lo no visible responde 404. */
@RestController
@RequestMapping("/api/v1/marketplace")
@Tag(name = "Portal", description = "Instituciones, listas y ofertas publicadas (público)")
public class MarketplaceController {

    private static final String SLUG = "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$";

    private final MarketplaceService marketplace;

    public MarketplaceController(MarketplaceService marketplace) {
        this.marketplace = marketplace;
    }

    @GetMapping("/institutions")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Instituciones con ofertas publicadas; búsqueda por nombre")
    public PageResult<InstitutionResult> institutions(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return marketplace.institutions(q, page, size);
    }

    @GetMapping("/school-lists")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Listas vigentes de una institución, con la cantidad de ofertas")
    public List<ListResult> lists(@RequestParam @Pattern(regexp = SLUG) String institution) {
        return marketplace.lists(institution);
    }

    @GetMapping("/school-lists/{versionId}")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Lista vigente con sus artículos")
    public ListDetail list(@PathVariable UUID versionId) {
        return marketplace.list(versionId);
    }

    @GetMapping("/offers")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Ofertas publicadas de una lista: con stock primero, luego por precio")
    public OfferSearchResponse offers(@RequestParam UUID listVersionId,
                                      @RequestParam(required = false) Payment payment,
                                      @RequestParam(required = false) @Pattern(regexp = SLUG) String seller,
                                      @RequestParam(required = false) @Size(min = 1, max = 100) String city,
                                      @RequestParam(defaultValue = "false") boolean inStock) {
        return OfferSearchResponse.from(marketplace.offers(listVersionId,
                new OfferFilter(payment, seller, city == null || city.isBlank() ? null : city.strip(), inStock)));
    }

    @GetMapping("/offers/{id}")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Detalle público de una oferta: kit, retiro, cobro y vendedor")
    public OfferDetailResponse offer(@PathVariable UUID id) {
        return OfferDetailResponse.from(marketplace.offer(id));
    }
}
