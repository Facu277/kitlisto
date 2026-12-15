package com.kitlisto.identity.auth;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.audit.AuditPseudonymizer;
import com.kitlisto.identity.ratelimit.LoginRateLimiter;
import com.kitlisto.identity.mfa.MfaService;
import com.kitlisto.identity.security.KitListoPrincipal;
import com.kitlisto.identity.security.PlatformAdminPrincipal;
import com.kitlisto.identity.user.AppUser;
import com.kitlisto.identity.user.UserRepository;
import com.kitlisto.shared.LogMasking;
import com.kitlisto.tenancy.ActiveMembership;
import com.kitlisto.tenancy.MembershipDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Autenticacion por email/contrasena. Respuestas indistinguibles para usuario inexistente, contrasena incorrecta,
 * usuario inactivo y usuario sin membresia (mismo 401, y se hashea contra un hash ficticio para igualar tiempos).
 * Nunca registra ni audita la contrasena ni el email en claro.
 *
 * <p>Cada intento admitido por el limitador queda reservado hasta que termina en fallo, exito o liberacion; el
 * hashing (verificacion y re-hash por actualizacion de parametros) ocurre siempre dentro del semaforo.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    static final int MAX_CONCURRENT_HASHES = 8;
    /** Espera corta por un hueco de hashing: si no hay, 503 con Retry-After en vez de encolar solicitudes. */
    static final long HASH_WAIT_MILLIS = 200;

    /** {@code principal}: {@link KitListoPrincipal} o {@link PlatformAdminPrincipal}; {@code authority}: su rol. */
    public record LoginResult(AuthenticatedPrincipal principal, String authority, MeResponse me) {
    }

    private final UserRepository users;
    private final MembershipDirectory memberships;
    private final PasswordEncoder encoder;
    private final LoginRateLimiter limiter;
    private final AuditLog audit;
    private final AuditPseudonymizer pseudonymizer;
    private final MfaService mfa;
    private final Semaphore hashing = new Semaphore(MAX_CONCURRENT_HASHES);
    /** Hash ficticio generado al arrancar: se usa cuando el usuario no existe para gastar el mismo tiempo. */
    private final String dummyHash;

    public AuthService(UserRepository users, MembershipDirectory memberships, PasswordEncoder encoder,
                       LoginRateLimiter limiter, AuditLog audit, AuditPseudonymizer pseudonymizer, MfaService mfa) {
        this.users = users;
        this.memberships = memberships;
        this.encoder = encoder;
        this.limiter = limiter;
        this.audit = audit;
        this.pseudonymizer = pseudonymizer;
        this.mfa = mfa;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    public static String normalizeEmail(String rawEmail) {
        return rawEmail.strip().toLowerCase(Locale.ROOT);
    }

    public LoginResult login(String rawEmail, String password, ClientInfo client) {
        return login(rawEmail, password, null, client);
    }

    public LoginResult login(String rawEmail, String password, String totpCode, ClientInfo client) {
        String email = normalizeEmail(rawEmail);
        String ip = client.rateLimitKey();

        LoginRateLimiter.Decision decision = limiter.check(ip, email);
        if (!decision.allowed()) {
            if (decision.auditable()) { // una sola fila por clave y ventana de bloqueo, no una por cada 429
                audit(AuditOutcome.DENIED, "AUTH_LOGIN_BLOCKED", ActorType.GUEST, null, null, email, client,
                        Map.of("scope", decision.scope().name().toLowerCase(Locale.ROOT)));
                log.warn("Login bloqueado por rate limit (scope={}, usuario={})", decision.scope(), LogMasking.maskEmail(email));
            }
            throw new TooManyAttemptsException(decision.retryAfterSeconds());
        }

        boolean settled = false;
        try {
            Verification verification = verify(email, password);
            AppUser user = verification.user();
            if (!verification.passwordOk()) {
                settled = true;
                return fail(ip, email, client, user, "invalid_credentials");
            }
            Optional<ActiveMembership> membership = memberships.findActiveByUser(user.id());
            if (membership.isEmpty() && user.isPlatformAdmin()) {
                boolean mfaVerified = false;
                if (user.mfaEnabled()) {
                    if (totpCode == null) {
                        // Contrasena correcta sin codigo: no cuenta como fallo (finally libera el intento reservado).
                        throw new MfaRequiredException();
                    }
                    if (!mfa.verifyLogin(user, totpCode)) {
                        settled = true;
                        return fail(ip, email, client, user, "invalid_mfa");
                    }
                    mfaVerified = true;
                }
                if (verification.upgradedHash() != null) {
                    users.updatePasswordHash(user.id(), verification.upgradedHash());
                }
                limiter.recordSuccess(ip, email);
                settled = true;
                audit(AuditOutcome.SUCCESS, "AUTH_LOGIN_SUCCEEDED", ActorType.USER, null, user.id(), email, client,
                        Map.of("platform_admin", true, "mfa", mfaVerified ? "verified" : "setup_pending"));
                PlatformAdminPrincipal admin = new PlatformAdminPrincipal(user.id(), mfaVerified);
                return new LoginResult(admin, admin.authority(), toAdminMe(user, mfaVerified));
            }
            if (membership.isEmpty()) {
                settled = true;
                return fail(ip, email, client, user, "no_active_membership");
            }
            if (verification.upgradedHash() != null) {
                users.updatePasswordHash(user.id(), verification.upgradedHash());
            }
            limiter.recordSuccess(ip, email);
            settled = true;
            ActiveMembership m = membership.get();
            audit(AuditOutcome.SUCCESS, "AUTH_LOGIN_SUCCEEDED", ActorType.USER, m.tenantId(), user.id(), email, client, Map.of());
            KitListoPrincipal principal = new KitListoPrincipal(user.id(), m.membershipId(), m.tenantId(), m.role());
            return new LoginResult(principal, m.role().authority(), toMe(user, m));
        } finally {
            if (!settled) {
                limiter.release(ip, email);
            }
        }
    }

    private record Verification(AppUser user, boolean passwordOk, String upgradedHash) {
    }

    /** Verificacion (y re-hash si cambiaron los parametros) dentro de un hueco del semaforo. */
    private Verification verify(String email, String password) {
        boolean acquired;
        try {
            acquired = hashing.tryAcquire(HASH_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AuthBusyException();
        }
        if (!acquired) {
            throw new AuthBusyException();
        }
        try {
            Optional<AppUser> found = users.findByEmail(email);
            if (found.isPresent() && found.get().isActive()) {
                AppUser user = found.get();
                boolean ok = encoder.matches(password, user.passwordHash());
                String upgraded = ok && encoder.upgradeEncoding(user.passwordHash()) ? encoder.encode(password) : null;
                return new Verification(user, ok, upgraded);
            }
            encoder.matches(password, dummyHash); // igualar tiempos; resultado descartado
            return new Verification(found.orElse(null), false, null);
        } finally {
            hashing.release();
        }
    }

    /** Datos de /auth/me para una sesion ya revalidada. */
    public Optional<MeResponse> me(KitListoPrincipal principal, ActiveMembership membership) {
        return users.findById(principal.userId()).map(user -> toMe(user, membership));
    }

    /** Datos de /auth/me de un admin de plataforma ya revalidado. */
    public Optional<MeResponse> adminMe(PlatformAdminPrincipal principal) {
        return users.findById(principal.userId()).map(user -> toAdminMe(user, principal.mfaVerified()));
    }

    public void auditLogout(UUID userId, UUID tenantId, ClientInfo client) {
        audit(AuditOutcome.SUCCESS, "AUTH_LOGOUT", ActorType.USER, tenantId, userId, null, client, Map.of());
    }

    private LoginResult fail(String ip, String email, ClientInfo client, AppUser user, String reason) {
        limiter.recordFailure(ip, email);
        audit(AuditOutcome.FAILURE, "AUTH_LOGIN_FAILED", ActorType.GUEST, null, user == null ? null : user.id(), email,
                client, Map.of("reason", reason));
        throw new InvalidCredentialsException();
    }

    private static MeResponse toAdminMe(AppUser user, boolean mfaVerified) {
        return new MeResponse(user.id(), user.email(), user.displayName(), null, PlatformAdminPrincipal.ROLE, null,
                !mfaVerified);
    }

    private static MeResponse toMe(AppUser user, ActiveMembership m) {
        return new MeResponse(user.id(), user.email(), user.displayName(), m.membershipId(), m.role().name(),
                new MeResponse.Tenant(m.tenantId(), m.tenantName(), m.tenantSlug(), m.tenantKind().name(),
                        m.tenantStatus()));
    }

    /**
     * Auditoria de autenticacion con el mejor esfuerzo: un fallo de auditoria se registra sin PII y no cambia la
     * respuesta. FAILURE/DENIED van en transaccion independiente; el evento de plataforma (tenant NULL) nunca se
     * escribe dentro de una transaccion fijada a un tenant.
     */
    private void audit(AuditOutcome outcome, String action, ActorType actorType, UUID tenantId, UUID actor, String email,
                       ClientInfo client, Map<String, Object> extra) {
        try {
            Map<String, Object> metadata = new LinkedHashMap<>();
            if (email != null) {
                metadata.put("email_hmac", pseudonymizer.hmac(email));
            }
            metadata.put("ip", client.truncatedIp());
            metadata.put("user_agent", client.userAgent());
            metadata.putAll(extra);
            AuditEvent event = AuditEvent.of(action, outcome, actorType, tenantId, actor, "app_user", actor, metadata);
            if (outcome == AuditOutcome.SUCCESS) {
                audit.record(event);
            } else {
                audit.recordIndependent(event);
            }
        } catch (RuntimeException ex) {
            log.error("No se pudo registrar el evento de auditoria {} ({})", action, ex.getClass().getSimpleName());
        }
    }
}
