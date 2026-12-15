package com.kitlisto.identity.account;

import com.kitlisto.identity.security.KitListoPrincipal;
import com.kitlisto.identity.security.PlatformAdminPrincipal;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Cuenta propia. Activacion publica con el enlace de invitacion (cabecera {@code X-Invitation-Token}, nunca en la URL
 * de la API; limite por IP) y cambio de contrasena de la sesion actual.
 */
@RestController
@RequestMapping("/api/v1/account")
@Tag(name = "Cuenta", description = "Activación por invitación y cambio de contraseña")
public class AccountController {

    static final String TOKEN_HEADER = "X-Invitation-Token";

    public record AcceptInvitationRequest(
            @NotBlank @Size(max = 128) @Schema(format = "password") String password) {
        @Override
        public String toString() {
            return "AcceptInvitationRequest[***]";
        }
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 128) @Schema(format = "password") String currentPassword,
            @NotBlank @Size(max = 128) @Schema(format = "password") String newPassword) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[***]";
        }
    }

    private final AccountService accounts;

    public AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/invitations/current")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Datos de la invitación del enlace (nombre, cuenta y vencimiento)")
    public ResponseEntity<AccountService.InvitationView> invitation(@RequestHeader(TOKEN_HEADER) String token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(accounts.invitation(token));
    }

    @PostMapping(path = "/invitations/current/accept", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Define la contraseña con el enlace de invitación (un solo uso)")
    public ResponseEntity<Void> accept(@RequestHeader(TOKEN_HEADER) String token,
                                       @Valid @RequestBody AcceptInvitationRequest body) {
        accounts.accept(token, body.password());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'BOOKSTORE_OWNER', 'BOOKSTORE_STAFF', 'INSTITUTION_ADMIN')")
    @Operation(summary = "Cambia la contraseña de la cuenta de la sesión")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal AuthenticatedPrincipal current,
                                               @Valid @RequestBody ChangePasswordRequest body) {
        UUID userId;
        UUID tenantId = null;
        if (current instanceof KitListoPrincipal principal) {
            userId = principal.userId();
            tenantId = principal.tenantId();
        } else if (current instanceof PlatformAdminPrincipal admin) {
            userId = admin.userId();
        } else {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        accounts.changePassword(userId, tenantId, body.currentPassword(), body.newPassword());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(AccountService.TooManyChangesException.class)
    ResponseEntity<ProblemDetail> tooMany(AccountService.TooManyChangesException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.retryAfterSeconds()))
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemResponses.problem(HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.ACCOUNT_RATE_LIMITED,
                        "Demasiados intentos", "Demasiados intentos. Probá de nuevo más tarde."));
    }
}
