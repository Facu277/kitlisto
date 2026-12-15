package com.kitlisto.identity.auth;

import com.kitlisto.identity.mfa.MfaService;
import com.kitlisto.identity.security.KitListoPrincipal;
import com.kitlisto.identity.security.PlatformAdminPrincipal;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.identity.security.SessionAttributes;
import com.kitlisto.tenancy.ActiveMembership;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DeferredCsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Autenticacion por sesion: csrf, login (JSON), me y logout. Sin registro publico. Admin de plataforma (6a): codigo
 * TOTP en el login y, la primera vez, alta del segundo factor (la sesion no tiene acceso de admin hasta confirmarlo).
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Sesion, CSRF y datos del usuario autenticado")
public class AuthController {

    static final Duration ADMIN_IDLE_TIMEOUT = Duration.ofMinutes(15);
    static final int MAX_MFA_ATTEMPTS = 5;

    /** Codigo de 6 digitos de la app autenticadora. */
    public record MfaCodeRequest(@NotBlank @Pattern(regexp = "\\d{6}") String code) {
        @Override
        public String toString() {
            return "MfaCodeRequest[***]";
        }
    }

    private final AuthService authService;
    private final MfaService mfaService;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final CookieCsrfTokenRepository csrfTokenRepository;
    private final Clock clock;
    private final SecurityContextHolderStrategy holderStrategy = SecurityContextHolder.getContextHolderStrategy();

    public AuthController(AuthService authService, SessionAuthenticationStrategy loginSessionAuthenticationStrategy,
                          SecurityContextRepository securityContextRepository,
                          CookieCsrfTokenRepository csrfTokenRepository, Clock clock, MfaService mfaService) {
        this.authService = authService;
        this.mfaService = mfaService;
        this.sessionStrategy = loginSessionAuthenticationStrategy;
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
        this.clock = clock;
    }

    @GetMapping("/csrf")
    @PreAuthorize("permitAll()")
    @Operation(summary = "Obtiene el token CSRF (tambien queda en la cookie XSRF-TOKEN)")
    public CsrfResponse csrf(HttpServletRequest request) {
        // Se devuelve el token crudo (el mismo de la cookie): con csrf.spa() la cabecera se compara en crudo.
        DeferredCsrfToken deferred = (DeferredCsrfToken) request.getAttribute(DeferredCsrfToken.class.getName());
        CsrfToken token = deferred.get();
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("permitAll()")
    @Operation(summary = "Inicia sesión (requiere X-XSRF-TOKEN y application/json)")
    public MeResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
                            HttpServletResponse response) {
        AuthService.LoginResult result = authService.login(body.email(), body.password(), body.totpCode(),
                ClientInfo.from(request));
        establish(result.principal(), result.authority(), request, response);
        HttpSession session = request.getSession();
        session.setAttribute(SessionAttributes.CREATED_AT, clock.millis());
        if (result.principal() instanceof PlatformAdminPrincipal) {
            session.setMaxInactiveInterval((int) ADMIN_IDLE_TIMEOUT.toSeconds());
        }
        return result.me();
    }

    /** Autentica la sesion: nuevo id de sesion, token CSRF rotado (emitido en esta respuesta) y contexto guardado. */
    private void establish(AuthenticatedPrincipal principal, String authority, HttpServletRequest request,
                           HttpServletResponse response) {
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority(authority)));
        sessionStrategy.onAuthentication(authentication, request, response); // nuevo id de sesion + rota CSRF
        SecurityContext context = holderStrategy.createEmptyContext();
        context.setAuthentication(authentication);
        holderStrategy.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        ((CsrfToken) request.getAttribute(CsrfToken.class.getName())).getToken();
    }

    @PostMapping("/mfa/setup")
    @PreAuthorize("hasRole('PLATFORM_ADMIN_MFA_SETUP')")
    @Operation(summary = "Admin: genera el secreto del segundo factor (TOTP) para cargarlo en la app autenticadora")
    public ResponseEntity<MfaService.Setup> mfaSetup(@AuthenticationPrincipal PlatformAdminPrincipal admin) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(mfaService.setup(admin.userId()));
    }

    @PostMapping(path = "/mfa/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('PLATFORM_ADMIN_MFA_SETUP')")
    @Operation(summary = "Admin: confirma el segundo factor con un código; la sesión pasa a tener acceso de admin")
    public ResponseEntity<MeResponse> mfaConfirm(@AuthenticationPrincipal PlatformAdminPrincipal admin,
                                                 @Valid @RequestBody MfaCodeRequest body,
                                                 HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (!mfaService.confirm(admin.userId(), body.code())) {
            Integer attempts = (Integer) session.getAttribute(SessionAttributes.MFA_ATTEMPTS);
            int next = attempts == null ? 1 : attempts + 1;
            if (next >= MAX_MFA_ATTEMPTS) {
                session.invalidate(); // demasiados intentos: hay que volver a iniciar sesion
                SecurityContextHolder.clearContext();
            } else {
                session.setAttribute(SessionAttributes.MFA_ATTEMPTS, next);
            }
            throw new InvalidRequestException(ErrorCodes.MFA_INVALID, "El código no es válido.");
        }
        session.removeAttribute(SessionAttributes.MFA_ATTEMPTS);
        PlatformAdminPrincipal verified = new PlatformAdminPrincipal(admin.userId(), true);
        establish(verified, verified.authority(), request, response);
        return authService.adminMe(verified).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(401).build());
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Usuario, librería y rol de la sesión actual")
    public ResponseEntity<MeResponse> me(@AuthenticationPrincipal AuthenticatedPrincipal current,
                                         HttpServletRequest request) {
        if (current instanceof PlatformAdminPrincipal admin) {
            return authService.adminMe(admin).map(ResponseEntity::ok)
                    .orElseGet(() -> ResponseEntity.status(401).build());
        }
        KitListoPrincipal principal = (KitListoPrincipal) current;
        ActiveMembership membership = (ActiveMembership) request.getAttribute(SessionAttributes.ACTIVE_MEMBERSHIP);
        return authService.me(principal, membership)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(401).build());
    }

    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Cierra la sesión (requiere X-XSRF-TOKEN)")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AuthenticatedPrincipal current,
                                       HttpServletRequest request,
                                       HttpServletResponse response) {
        if (current instanceof KitListoPrincipal principal) {
            authService.auditLogout(principal.userId(), principal.tenantId(), ClientInfo.from(request));
        } else if (current instanceof PlatformAdminPrincipal admin) {
            authService.auditLogout(admin.userId(), null, ClientInfo.from(request));
        }
        // Invalidacion manual (SecurityContextLogoutHandler registra el id de sesion crudo a nivel DEBUG).
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate(); // borra la fila y expira la cookie
        }
        SecurityContextHolder.clearContext();
        csrfTokenRepository.saveToken(null, request, response);                        // expira XSRF-TOKEN
        return ResponseEntity.noContent().build();
    }
}
