package com.kitlisto.orders.web;

import com.kitlisto.orders.GuestOrderService;
import com.kitlisto.orders.OrderModels.Created;
import com.kitlisto.orders.OrderModels.NewOrder;
import com.kitlisto.orders.OrderTokens;
import com.kitlisto.orders.web.OrderRequests.CreateOrderRequest;
import com.kitlisto.orders.web.OrderRequests.ResendLinkRequest;
import com.kitlisto.orders.web.OrderRequests.ResolvePaymentRequest;
import com.kitlisto.orders.web.OrderRequests.SimulatedPaymentRequest;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.orders.web.OrderResponses.CreatedOrderResponse;
import com.kitlisto.orders.web.OrderResponses.PublicOrderResponse;
import com.kitlisto.shared.ResourceNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Pedidos del comprador invitado (sin cuenta). Publicos con CSRF y limite por IP. El enlace privado viaja en la
 * cabecera {@code X-Order-Token}, nunca en la URL de la API (no queda en logs de acceso).
 */
@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Pedidos (comprador)", description = "Reservas de kits sin cuenta, con enlace privado")
public class OrderController {

    static final String TOKEN_HEADER = "X-Order-Token";

    private final GuestOrderService orders;

    public OrderController(GuestOrderService orders) {
        this.orders = orders;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Pide un kit (en el local, sena u online). Idempotency-Key obligatoria; devuelve el enlace privado")
    public ResponseEntity<CreatedOrderResponse> create(@RequestHeader("Idempotency-Key") UUID idempotencyKey,
                                                       @Valid @RequestBody CreateOrderRequest body) {
        Created created = orders.create(new NewOrder(body.offerId(), body.storeId(), body.quantity(),
                body.paymentMethod(), body.buyerName(),
                body.buyerEmail(), body.buyerPhone(), idempotencyKey));
        return ResponseEntity.status(created.replayed() ? 200 : 201)
                .header("Cache-Control", "no-store")
                .body(CreatedOrderResponse.from(created));
    }

    @GetMapping("/current")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Pedido del enlace privado (cabecera X-Order-Token)")
    public ResponseEntity<PublicOrderResponse> current(@RequestHeader(TOKEN_HEADER) String token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(PublicOrderResponse.from(orders.current(checked(token))));
    }

    @PostMapping("/current/cancel")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Cancela el pedido del enlace (pendiente o confirmado) y libera el stock")
    public ResponseEntity<PublicOrderResponse> cancel(@RequestHeader(TOKEN_HEADER) String token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(PublicOrderResponse.from(orders.cancel(checked(token))));
    }

    @PostMapping(path = "/current/payments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Pago simulado (sena u online) del pedido del enlace; solo local/test/demo, sin dinero real")
    public ResponseEntity<PublicOrderResponse> pay(@RequestHeader(TOKEN_HEADER) String token,
                                                   @RequestHeader("Idempotency-Key") UUID idempotencyKey,
                                                   @Valid @RequestBody SimulatedPaymentRequest body) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(PublicOrderResponse.from(
                orders.pay(checked(token), PaymentProvider.Status.valueOf(body.outcome()), idempotencyKey)));
    }

    @PostMapping(path = "/current/payments/{paymentId}/resolve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Resuelve un pago simulado pendiente del pedido del enlace (aprobado o rechazado)")
    public ResponseEntity<PublicOrderResponse> resolve(@RequestHeader(TOKEN_HEADER) String token,
                                                       @PathVariable UUID paymentId,
                                                       @Valid @RequestBody ResolvePaymentRequest body) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(PublicOrderResponse.from(
                orders.resolvePayment(checked(token), paymentId, PaymentProvider.Status.valueOf(body.outcome()))));
    }

    @PostMapping(path = "/link-resend", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Reenvia un enlace privado nuevo al email del pedido; responde 202 exista o no el pedido")
    public ResponseEntity<Void> resendLink(@Valid @RequestBody ResendLinkRequest body) {
        orders.resendLink(body.code(), body.email());
        return ResponseEntity.accepted().header("Cache-Control", "no-store").build();
    }

    private static String checked(String token) {
        if (!OrderTokens.wellFormed(token)) {
            throw new ResourceNotFoundException();
        }
        return token;
    }
}
