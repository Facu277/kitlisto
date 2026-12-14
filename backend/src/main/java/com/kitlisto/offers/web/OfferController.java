package com.kitlisto.offers.web;

import com.kitlisto.offers.OfferModels.Deposit;
import com.kitlisto.offers.OfferModels.Line;
import com.kitlisto.offers.OfferModels.OfferDetail;
import com.kitlisto.offers.OfferModels.Settings;
import com.kitlisto.offers.OfferService;
import com.kitlisto.offers.web.OfferRequests.CreateOfferRequest;
import com.kitlisto.offers.web.OfferRequests.OfferItemsRequest;
import com.kitlisto.offers.web.OfferRequests.OfferSettingsRequest;
import com.kitlisto.offers.web.OfferResponses.OfferDetailResponse;
import com.kitlisto.offers.web.OfferResponses.OfferSummaryResponse;
import com.kitlisto.shared.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Ofertas de la libreria autenticada. Lectura: OWNER y STAFF. Escritura: solo OWNER. */
@RestController
@RequestMapping("/api/v1/bookstore/offers")
@Tag(name = "Ofertas", description = "Kits y ofertas de la librería")
public class OfferController {

    private final OfferService offers;

    public OfferController(OfferService offers) {
        this.offers = offers;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Ofertas de la librería, filtrables por estado y versión de lista")
    public PageResult<OfferSummaryResponse> list(
            @RequestParam(required = false) @Pattern(regexp = "DRAFT|PUBLISHED|PAUSED|OUT_OF_STOCK|EXPIRED|ARCHIVED") String status,
            @RequestParam(required = false) UUID listVersionId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return offers.list(status, listVersionId, page, size).map(OfferSummaryResponse::from);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Detalle: kit, precio sugerido y lo que falta para publicar")
    public OfferDetailResponse get(@PathVariable UUID id) {
        return OfferDetailResponse.from(offers.get(id));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Crea una oferta en borrador sobre la versión vigente de una lista (solo propietario)")
    public ResponseEntity<OfferDetailResponse> create(@Valid @RequestBody CreateOfferRequest body) {
        OfferDetail created = offers.create(body.listVersionId(), body.title(), body.fromMappings());
        return ResponseEntity.status(201)
                .header(HttpHeaders.LOCATION, "/api/v1/bookstore/offers/" + created.offer().id())
                .body(OfferDetailResponse.from(created));
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Reemplaza título, descripción, precio, vigencia, sucursales y cobro (solo propietario)")
    public OfferDetailResponse updateSettings(@PathVariable UUID id, @Valid @RequestBody OfferSettingsRequest body) {
        Deposit deposit = body.deposit() == null ? null : new Deposit(body.deposit().type(), body.deposit().value());
        return OfferDetailResponse.from(offers.updateSettings(id, body.revision(), new Settings(body.title(),
                body.description(), body.price(), body.validFrom(), body.validUntil(), body.storeIds(),
                body.payAtStore(), deposit, body.payOnline())));
    }

    @PutMapping(path = "/{id}/items", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Reemplaza las líneas del kit (solo propietario)")
    public OfferDetailResponse replaceItems(@PathVariable UUID id, @Valid @RequestBody OfferItemsRequest body) {
        return OfferDetailResponse.from(offers.replaceItems(id, body.revision(),
                body.items().stream().map(l -> new Line(l.position(), l.productId(), l.quantity())).toList()));
    }
}
