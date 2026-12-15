package com.kitlisto.messaging.web;

import com.kitlisto.messaging.BookstoreInquiryService;
import com.kitlisto.messaging.web.InquiryDtos.InquiryResponse;
import com.kitlisto.messaging.web.InquiryDtos.InquirySummaryResponse;
import com.kitlisto.messaging.web.InquiryDtos.InquiryUnreadResponse;
import com.kitlisto.messaging.web.MessageDtos.MessageResponse;
import com.kitlisto.messaging.web.MessageDtos.PostMessageRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportRequest;
import com.kitlisto.messaging.web.MessageDtos.ReportResponse;
import com.kitlisto.shared.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Bandeja de consultas de la librería (OWNER y STAFF). */
@RestController
@RequestMapping("/api/v1/bookstore/inquiries")
@Tag(name = "Consultas (librería)", description = "Preguntas de compradores sobre las ofertas")
public class BookstoreInquiryController {

    private final BookstoreInquiryService inquiries;

    public BookstoreInquiryController(BookstoreInquiryService inquiries) {
        this.inquiries = inquiries;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Consultas, de la de actividad más reciente a la más vieja")
    public PageResult<InquirySummaryResponse> list(
            @RequestParam(required = false) @Pattern(regexp = "OPEN|CLOSED") String status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var result = inquiries.list(status, page, size);
        return PageResult.of(result.items().stream().map(InquirySummaryResponse::from).toList(), result.page(),
                result.size(), result.totalElements());
    }

    @GetMapping("/unread")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Mensajes de compradores sin leer en consultas abiertas")
    public InquiryUnreadResponse unread() {
        return new InquiryUnreadResponse(inquiries.unread());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Detalle de una consulta con sus mensajes")
    public InquiryResponse get(@PathVariable UUID id) {
        return InquiryResponse.from(inquiries.get(id));
    }

    @PostMapping(path = "/{id}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Responde al comprador (solo texto)")
    public ResponseEntity<MessageResponse> post(@PathVariable UUID id, @Valid @RequestBody PostMessageRequest body) {
        return ResponseEntity.status(201).body(MessageResponse.from(inquiries.post(id, body.body())));
    }

    @PostMapping("/{id}/read")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Marca la consulta como leída")
    public ResponseEntity<Void> read(@PathVariable UUID id) {
        inquiries.read(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/{id}/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Denuncia la conversación ante la administración (motivo de una lista; la otra parte no se entera)")
    public ResponseEntity<ReportResponse> report(@PathVariable UUID id, @Valid @RequestBody ReportRequest body) {
        return ReportResponse.entity(inquiries.report(id, body.reason()));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Cierra la consulta")
    public InquiryResponse close(@PathVariable UUID id) {
        return InquiryResponse.from(inquiries.close(id));
    }
}
