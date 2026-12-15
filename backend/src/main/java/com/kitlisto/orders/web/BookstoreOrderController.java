package com.kitlisto.orders.web;

import com.kitlisto.orders.OrderService;
import com.kitlisto.orders.OrderWhatsApp;
import com.kitlisto.orders.web.OrderRequests.RejectOrderRequest;
import com.kitlisto.orders.web.OrderResponses.BookstoreOrderDetail;
import com.kitlisto.orders.web.OrderResponses.BookstoreOrderSummary;
import com.kitlisto.shared.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Pedidos de la libreria. Leer y preparar/listo/entregado: OWNER y STAFF. Confirmar y rechazar: solo OWNER. */
@RestController
@RequestMapping("/api/v1/bookstore/orders")
@Tag(name = "Pedidos (librería)", description = "Pedidos recibidos y su preparación")
public class BookstoreOrderController {

    private final OrderService orders;
    private final OrderWhatsApp whatsApp;

    public BookstoreOrderController(OrderService orders, OrderWhatsApp whatsApp) {
        this.whatsApp = whatsApp;
        this.orders = orders;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Pedidos de la librería, del más nuevo al más viejo, filtrables por estado")
    public PageResult<BookstoreOrderSummary> list(
            @RequestParam(required = false)
            @Pattern(regexp = "AWAITING_DEPOSIT|AWAITING_ONLINE_PAYMENT|REQUESTED|CONFIRMED|PREPARING|READY_FOR_PICKUP|COMPLETED|CANCELLED|EXPIRED|REJECTED")
            String status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return orders.list(status, page, size).map(BookstoreOrderSummary::from);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Detalle del pedido con los datos de contacto del comprador")
    public BookstoreOrderDetail get(@PathVariable UUID id) {
        return detail(orders.get(id));
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Confirma un pedido pendiente (solo propietario)")
    public BookstoreOrderDetail confirm(@PathVariable UUID id) {
        orders.settle(id);
        return detail(orders.confirm(id));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Rechaza un pedido pendiente y libera el stock (solo propietario)")
    public BookstoreOrderDetail reject(@PathVariable UUID id,
                                       @Valid @RequestBody(required = false) RejectOrderRequest body) {
        String reason = body == null || body.reason() == null || body.reason().isBlank() ? null : body.reason().strip();
        orders.settle(id);
        return detail(orders.reject(id, reason));
    }

    @PostMapping("/{id}/prepare")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Marca el pedido confirmado como en preparación")
    public BookstoreOrderDetail prepare(@PathVariable UUID id) {
        orders.settle(id);
        return detail(orders.prepare(id));
    }

    @PostMapping("/{id}/ready")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Marca el pedido como listo para retirar")
    public BookstoreOrderDetail ready(@PathVariable UUID id) {
        orders.settle(id);
        return detail(orders.ready(id));
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Marca el pedido como entregado")
    public BookstoreOrderDetail complete(@PathVariable UUID id) {
        orders.settle(id);
        return detail(orders.complete(id));
    }

    private BookstoreOrderDetail detail(com.kitlisto.orders.OrderModels.OrderDetail d) {
        return BookstoreOrderDetail.from(d, whatsApp.url(d.order()));
    }
}
