package com.kitlisto.messaging.web;

import com.kitlisto.messaging.BookstoreMessageService;
import com.kitlisto.messaging.MessagingModels.UnreadByOrder;
import com.kitlisto.messaging.web.MessageDtos.MessageResponse;
import com.kitlisto.messaging.web.MessageDtos.PostMessageRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportResponse;
import com.kitlisto.messaging.web.MessageDtos.ThreadResponse;
import com.kitlisto.messaging.web.MessageDtos.UnreadResponse;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Mensajes de la libreria (OWNER y STAFF) sobre sus pedidos. */
@RestController
@Tag(name = "Mensajes (librería)", description = "Conversaciones de los pedidos recibidos")
public class BookstoreMessageController {

    private final BookstoreMessageService messages;

    public BookstoreMessageController(BookstoreMessageService messages) {
        this.messages = messages;
    }

    @GetMapping("/api/v1/bookstore/orders/{orderId}/messages")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Conversación de un pedido")
    public ThreadResponse thread(@PathVariable UUID orderId) {
        return ThreadResponse.from(messages.thread(orderId));
    }

    @PostMapping(path = "/api/v1/bookstore/orders/{orderId}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Escribe al comprador (solo texto)")
    public ResponseEntity<MessageResponse> post(@PathVariable UUID orderId, @Valid @RequestBody PostMessageRequest body) {
        return ResponseEntity.status(201).body(MessageResponse.from(messages.post(orderId, body.body())));
    }

    @PostMapping(path = "/api/v1/bookstore/orders/{orderId}/messages/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Denuncia la conversación ante la administración (motivo de una lista; la otra parte no se entera)")
    public ResponseEntity<ReportResponse> report(@PathVariable UUID orderId, @Valid @RequestBody ReportRequest body) {
        return ReportResponse.entity(messages.report(orderId, body.reason()));
    }

    @PostMapping("/api/v1/bookstore/orders/{orderId}/messages/read")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Marca la conversación como leída")
    public ResponseEntity<Void> read(@PathVariable UUID orderId) {
        messages.read(orderId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/bookstore/messages/unread")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Mensajes de compradores sin leer, por pedido")
    public UnreadResponse unread() {
        List<UnreadByOrder> unread = messages.unread();
        return new UnreadResponse(unread.stream().mapToInt(UnreadByOrder::unread).sum(), unread);
    }
}
