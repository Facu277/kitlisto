package com.kitlisto.identity.admin;

import com.kitlisto.identity.admin.ModerationService.Outcome;
import com.kitlisto.identity.admin.ModerationService.ReportMessages;
import com.kitlisto.identity.security.PlatformAdminPrincipal;
import com.kitlisto.messaging.ModerationQueries.ReportRow;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.SafeText;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Denuncias de conversaciones (6b). Solo PLATFORM_ADMIN con segundo factor confirmado. */
@RestController
@RequestMapping("/api/v1/admin/reports")
@Tag(name = "Moderación", description = "Denuncias de conversaciones hechas por compradores o librerías")
public class ModerationController {

    private static final String ADMIN = "hasRole('PLATFORM_ADMIN')";

    /** {@code note}: uso interno; no copiar texto de los mensajes. */
    public record ResolveRequest(@NotNull Outcome outcome, @Size(max = 300) @SafeText String note,
                                 boolean closeConversation) {
    }

    private final ModerationService moderation;

    public ModerationController(ModerationService moderation) {
        this.moderation = moderation;
    }

    @GetMapping
    @PreAuthorize(ADMIN)
    @Operation(summary = "Denuncias (abiertas primero), solo metadatos")
    public PageResult<ReportRow> list(@AuthenticationPrincipal PlatformAdminPrincipal me,
                                      @RequestParam(required = false)
                                      @Pattern(regexp = "OPEN|DISMISSED|ACTION_TAKEN") String status,
                                      @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
                                      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return moderation.list(me.userId(), status, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Detalle de una denuncia, solo metadatos")
    public ReportRow get(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id) {
        return moderation.get(me.userId(), id);
    }

    @PostMapping("/{id}/messages")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Lee el texto de la conversación denunciada (solo con la denuncia abierta; queda auditado)")
    public ResponseEntity<ReportMessages> messages(@AuthenticationPrincipal PlatformAdminPrincipal me,
                                                   @PathVariable UUID id) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(moderation.readMessages(me.userId(), id));
    }

    @PostMapping(path = "/{id}/resolve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Resuelve las denuncias abiertas de la conversación y opcionalmente la cierra")
    public ReportRow resolve(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id,
                             @Valid @RequestBody ResolveRequest body) {
        return moderation.resolve(me.userId(), id, body.outcome(), body.note(), body.closeConversation());
    }
}
