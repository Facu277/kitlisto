package com.kitlisto.identity.account;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.identity.account.AccountRepository.Invitation;
import com.kitlisto.identity.user.AppUser;
import com.kitlisto.identity.user.UserRepository;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.FixedWindowLimiter;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.PlatformTransactions;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Cuenta propia: activacion por invitacion (define la contrasena con el enlace de un solo uso) y cambio de contrasena.
 * Un enlace inexistente, vencido, usado o reemplazado responde siempre el mismo 404.
 */
@Service
public class AccountService {

    public static final int MIN_PASSWORD = 12;
    public static final int MAX_PASSWORD = 128;
    static final int PASSWORD_CHANGES_PER_WINDOW = 5;
    static final Duration PASSWORD_WINDOW = Duration.ofMinutes(15);

    /** Datos que ve quien abre el enlace: su nombre, la cuenta y el vencimiento (el email no se muestra). */
    public record InvitationView(String displayName, String tenantName, Instant expiresAt) {
    }

    /** Demasiados cambios de contrasena seguidos (429). */
    public static class TooManyChangesException extends RuntimeException {
        private final long retryAfterSeconds;

        public TooManyChangesException(long retryAfterSeconds) {
            super("Demasiados intentos");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    private final PlatformTransactions transactions;
    private final AccountRepository repository;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AuditLog audit;
    private final Clock clock;
    private final FixedWindowLimiter passwordLimiter;

    AccountService(PlatformTransactions transactions, AccountRepository repository, UserRepository users,
                   PasswordEncoder encoder, AuditLog audit, Clock clock) {
        this.transactions = transactions;
        this.repository = repository;
        this.users = users;
        this.encoder = encoder;
        this.audit = audit;
        this.clock = clock;
        this.passwordLimiter = new FixedWindowLimiter(clock, 10_000, PASSWORD_WINDOW);
    }

    public InvitationView invitation(String token) {
        String hash = hashOf(token);
        return transactions.withInvitationToken(hash, () -> {
            Invitation invitation = usable(repository.lockByToken(hash).orElseThrow(ResourceNotFoundException::new));
            return new InvitationView(invitation.displayName(), invitation.tenantName(), invitation.expiresAt());
        });
    }

    /** Define la contrasena y marca el enlace como usado (todo o nada). */
    public void accept(String token, String password) {
        validatePassword(password);
        String hash = hashOf(token);
        String passwordHash = encoder.encode(password);
        transactions.withInvitationToken(hash, () -> {
            Invitation invitation = usable(repository.lockByToken(hash).orElseThrow(ResourceNotFoundException::new));
            if (!repository.markUsed(invitation.id(), clock.instant())) {
                throw new ResourceNotFoundException();
            }
            users.updatePasswordHash(invitation.userId(), passwordHash);
            audit.record(AuditEvent.of("ACCOUNT_ACTIVATED", AuditOutcome.SUCCESS, ActorType.USER,
                    invitation.tenantId(), invitation.userId(), "app_user", invitation.userId(), Map.of()));
            return null;
        });
    }

    /** Cambio de contrasena de la sesion actual; {@code tenantId} null para un admin de plataforma. */
    public void changePassword(UUID userId, UUID tenantId, String current, String next) {
        long retryAfter = passwordLimiter.acquire(userId.toString(), PASSWORD_CHANGES_PER_WINDOW, PASSWORD_WINDOW);
        if (retryAfter > 0) {
            throw new TooManyChangesException(retryAfter);
        }
        validatePassword(next);
        AppUser user = users.findById(userId).filter(AppUser::isActive).orElseThrow(ResourceNotFoundException::new);
        if (!encoder.matches(current, user.passwordHash())) {
            audit.recordIndependent(AuditEvent.of("ACCOUNT_PASSWORD_CHANGE_FAILED", AuditOutcome.FAILURE,
                    ActorType.USER, tenantId, userId, "app_user", userId, Map.of("reason", "wrong_current")));
            throw new InvalidRequestException(ErrorCodes.PASSWORD_INVALID, "La contraseña actual no es correcta.");
        }
        if (encoder.matches(next, user.passwordHash())) {
            throw new InvalidRequestException(ErrorCodes.PASSWORD_INVALID, "La contraseña nueva debe ser distinta.");
        }
        users.updatePasswordHash(userId, encoder.encode(next));
        audit.record(AuditEvent.of("ACCOUNT_PASSWORD_CHANGED", AuditOutcome.SUCCESS, ActorType.USER, tenantId, userId,
                "app_user", userId, Map.of()));
    }

    private Invitation usable(Invitation invitation) {
        if (invitation.used() || invitation.revoked() || !invitation.expiresAt().isAfter(clock.instant())) {
            throw new ResourceNotFoundException();
        }
        return invitation;
    }

    private static String hashOf(String token) {
        if (!InvitationTokens.wellFormed(token)) {
            throw new ResourceNotFoundException();
        }
        return InvitationTokens.hash(token);
    }

    static void validatePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD
                || password.isBlank()) {
            throw new InvalidRequestException(ErrorCodes.PASSWORD_INVALID,
                    "La contraseña debe tener entre " + MIN_PASSWORD + " y " + MAX_PASSWORD + " caracteres.");
        }
    }
}
