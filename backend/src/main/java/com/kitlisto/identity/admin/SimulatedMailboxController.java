package com.kitlisto.identity.admin;

import com.kitlisto.identity.security.PlatformAdminPrincipal;
import com.kitlisto.providers.SimulatedMailbox;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Buzón del email simulado (6e). Solo PLATFORM_ADMIN con segundo factor. POST: la lectura queda auditada. */
@RestController
@RequestMapping("/api/v1/admin/simulated-emails")
@Tag(name = "Administración", description = "Altas, verificación, suspensión y auditoría de la plataforma")
public class SimulatedMailboxController {

    private final SimulatedMailboxService mailbox;

    public SimulatedMailboxController(SimulatedMailboxService mailbox) {
        this.mailbox = mailbox;
    }

    @PostMapping("/read")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @Operation(summary = "Últimos emails simulados (destinatario enmascarado, sin cuerpos de mensajes); lectura auditada")
    public List<SimulatedMailboxService.Email> read(@AuthenticationPrincipal PlatformAdminPrincipal me,
                                                    @RequestParam(defaultValue = "50") @Min(1)
                                                    @Max(SimulatedMailbox.MAX_RECENT) int limit) {
        return mailbox.read(me.userId(), limit);
    }
}
