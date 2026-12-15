package com.kitlisto.messaging.web;

import com.kitlisto.messaging.GuestMessageService;
import com.kitlisto.messaging.web.MessageDtos.MessageResponse;
import com.kitlisto.messaging.web.MessageDtos.PostMessageRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportResponse;
import com.kitlisto.messaging.web.MessageDtos.ThreadResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mensajes del comprador con su enlace privado (cabecera {@code X-Order-Token}, nunca en la URL). Publicos con CSRF y
 * limite por IP (filtro de pedidos).
 */
@RestController
@RequestMapping("/api/v1/orders/current/messages")
@Tag(name = "Mensajes (comprador)", description = "Conversación del pedido con la librería")
public class GuestMessageController {

    private static final String TOKEN_HEADER = "X-Order-Token";

    private final GuestMessageService messages;

    public GuestMessageController(GuestMessageService messages) {
        this.messages = messages;
    }

    @GetMapping
    @PreAuthorize("permitAll()")
    @Operation(summary = "Conversación del pedido del enlace")
    public ResponseEntity<ThreadResponse> thread(@RequestHeader(TOKEN_HEADER) String token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(ThreadResponse.from(messages.thread(token)));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Escribe a la librería (solo texto)")
    public ResponseEntity<MessageResponse> post(@RequestHeader(TOKEN_HEADER) String token,
                                                @Valid @RequestBody PostMessageRequest body) {
        return ResponseEntity.status(201).header("Cache-Control", "no-store")
                .body(MessageResponse.from(messages.post(token, body.body())));
    }

    @PostMapping(path = "/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Denuncia la conversación ante la administración (motivo de una lista; la otra parte no se entera)")
    public ResponseEntity<ReportResponse> report(@RequestHeader(TOKEN_HEADER) String token,
                                                 @Valid @RequestBody ReportRequest body) {
        return ReportResponse.entity(messages.report(token, body.reason()));
    }

    @PostMapping("/read")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Marca la conversación como leída")
    public ResponseEntity<Void> read(@RequestHeader(TOKEN_HEADER) String token) {
        messages.read(token);
        return ResponseEntity.noContent().build();
    }
}
