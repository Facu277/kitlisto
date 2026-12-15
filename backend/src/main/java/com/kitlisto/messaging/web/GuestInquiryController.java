package com.kitlisto.messaging.web;

import com.kitlisto.messaging.GuestInquiryService;
import com.kitlisto.messaging.MessagingModels.CreatedInquiry;
import com.kitlisto.messaging.MessagingModels.NewInquiry;
import com.kitlisto.messaging.web.InquiryDtos.CreateInquiryRequest;
import com.kitlisto.messaging.web.InquiryDtos.CreatedInquiryResponse;
import com.kitlisto.messaging.web.InquiryDtos.InquiryResponse;
import com.kitlisto.messaging.web.InquiryDtos.ResendInquiryLinksRequest;
import com.kitlisto.messaging.web.MessageDtos.MessageResponse;
import com.kitlisto.messaging.web.MessageDtos.PostMessageRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportResponse;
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

import java.util.UUID;

/**
 * Consultas del comprador invitado sobre una oferta visible. Publicas con CSRF y limite por IP. El enlace privado
 * viaja en la cabecera {@code X-Conversation-Token}, nunca en la URL de la API.
 */
@RestController
@RequestMapping("/api/v1/conversations")
@Tag(name = "Consultas (comprador)", description = "Preguntas a la librería sobre una oferta, sin pedido")
public class GuestInquiryController {

    private static final String TOKEN_HEADER = "X-Conversation-Token";

    private final GuestInquiryService inquiries;

    public GuestInquiryController(GuestInquiryService inquiries) {
        this.inquiries = inquiries;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Crea una consulta sobre una oferta visible. Idempotency-Key obligatoria; devuelve el enlace")
    public ResponseEntity<CreatedInquiryResponse> create(@RequestHeader("Idempotency-Key") UUID idempotencyKey,
                                                         @Valid @RequestBody CreateInquiryRequest body) {
        CreatedInquiry created = inquiries.create(new NewInquiry(body.offerId(), body.buyerName(), body.buyerEmail(),
                body.body(), idempotencyKey));
        return ResponseEntity.status(created.replayed() ? 200 : 201).header("Cache-Control", "no-store")
                .body(new CreatedInquiryResponse(created.accessToken(), created.replayed(),
                        InquiryResponse.from(created.view())));
    }

    @GetMapping("/current")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Consulta del enlace privado")
    public ResponseEntity<InquiryResponse> current(@RequestHeader(TOKEN_HEADER) String token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(InquiryResponse.from(inquiries.current(token)));
    }

    @PostMapping(path = "/current/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Escribe a la librería en la consulta del enlace")
    public ResponseEntity<MessageResponse> post(@RequestHeader(TOKEN_HEADER) String token,
                                                @Valid @RequestBody PostMessageRequest body) {
        return ResponseEntity.status(201).header("Cache-Control", "no-store")
                .body(MessageResponse.from(inquiries.post(token, body.body())));
    }

    @PostMapping("/current/read")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Marca la consulta como leída")
    public ResponseEntity<Void> read(@RequestHeader(TOKEN_HEADER) String token) {
        inquiries.read(token);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/current/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Denuncia la conversación ante la administración (motivo de una lista; la otra parte no se entera)")
    public ResponseEntity<ReportResponse> report(@RequestHeader(TOKEN_HEADER) String token,
                                                 @Valid @RequestBody ReportRequest body) {
        return ReportResponse.entity(inquiries.report(token, body.reason()));
    }

    @PostMapping("/current/close")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Cierra la consulta del enlace")
    public ResponseEntity<InquiryResponse> close(@RequestHeader(TOKEN_HEADER) String token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(InquiryResponse.from(inquiries.close(token)));
    }

    @PostMapping(path = "/link-resend", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Reenvía enlaces nuevos de las consultas abiertas de un email; 202 siempre")
    public ResponseEntity<Void> resend(@Valid @RequestBody ResendInquiryLinksRequest body) {
        inquiries.resendLinks(body.email());
        return ResponseEntity.accepted().header("Cache-Control", "no-store").build();
    }
}
