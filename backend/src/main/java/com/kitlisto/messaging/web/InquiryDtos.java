package com.kitlisto.messaging.web;

import com.kitlisto.messaging.MessagingModels;
import com.kitlisto.messaging.MessagingModels.Inquiry;
import com.kitlisto.messaging.MessagingModels.InquirySummary;
import com.kitlisto.messaging.MessagingModels.InquiryView;
import com.kitlisto.messaging.web.MessageDtos.MessageResponse;
import com.kitlisto.shared.SafeText;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Cuerpos y respuestas de consultas. Nunca incluyen tenant, hash del enlace ni clave de idempotencia. */
public final class InquiryDtos {

    private InquiryDtos() {
    }

    /** Datos minimos del adulto: nombre y email (obligatorio). Nunca datos de alumnos. */
    public record CreateInquiryRequest(@NotNull UUID offerId,
                                       @NotBlank @Size(max = 80) @SafeText String buyerName,
                                       @NotBlank @Size(max = 254) @SafeText String buyerEmail,
                                       @NotBlank @Size(max = MessagingModels.MAX_BODY)
                                       @SafeText(allowLineBreaks = true) String body,
                                       @AssertTrue(message = "debe aceptar el aviso de privacidad") boolean acceptTerms) {
        @Override
        public String toString() {
            return "CreateInquiryRequest[***]";
        }
    }

    public record ResendInquiryLinksRequest(@NotBlank @Size(max = 254) @SafeText String email) {
        @Override
        public String toString() {
            return "ResendInquiryLinksRequest[***]";
        }
    }

    /** Consulta vista por una de las partes. {@code writable}: abierta. */
    public record InquiryResponse(UUID id, UUID offerId, String offerTitle, String sellerName, String status,
                                  String buyerName, String buyerEmail, boolean anonymized, Instant createdAt,
                                  Instant lastActivityAt, Instant closedAt, List<MessageResponse> messages, int unread,
                                  boolean writable, boolean moderationClosed) {
        static InquiryResponse from(InquiryView v) {
            Inquiry i = v.inquiry();
            return new InquiryResponse(i.id(), i.offerId(), i.offerTitle(), i.sellerName(), i.status(), i.buyerName(),
                    i.buyerEmail(), i.anonymized(), i.createdAt(), i.lastActivityAt(), i.closedAt(),
                    v.messages().stream().map(MessageResponse::from).toList(), v.unread(), i.open() && !i.moderationClosed(),
                    i.moderationClosed());
        }

        @Override
        public String toString() {
            return "InquiryResponse[***]";
        }
    }

    /** Consulta recien creada: el enlace privado ({@code accessToken}) solo viaja en esta respuesta. */
    public record CreatedInquiryResponse(String accessToken, boolean replayed, InquiryResponse inquiry) {
        @Override
        public String toString() {
            return "CreatedInquiryResponse[***]";
        }
    }

    public record InquirySummaryResponse(UUID id, String offerTitle, String status, String buyerName,
                                         Instant createdAt, Instant lastActivityAt, int unread, boolean anonymized) {
        static InquirySummaryResponse from(InquirySummary s) {
            Inquiry i = s.inquiry();
            return new InquirySummaryResponse(i.id(), i.offerTitle(), i.status(), i.buyerName(), i.createdAt(),
                    i.lastActivityAt(), s.unread(), i.anonymized());
        }
    }

    public record InquiryUnreadResponse(int total) {
    }
}
