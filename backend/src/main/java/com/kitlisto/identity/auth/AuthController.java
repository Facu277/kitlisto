package com.kitlisto.identity.auth;

import com.kitlisto.identity.security.KitListoPrincipal;
import com.kitlisto.identity.security.SessionAttributes;
import com.kitlisto.tenancy.ActiveMembership;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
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
import java.util.List;

/** Autenticacion por sesion: csrf, login (JSON), me y logout. Sin registro publico en 1b. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Sesion, CSRF y datos del usuario autenticado")
public class AuthController {

    private final AuthService authService;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final CookieCsrfTokenRepository csrfTokenRepository;
    private final Clock clock;
    private final SecurityContextHolderStrategy holderStrategy = SecurityContextHolder.getContextHolderStrategy();

    public AuthController(AuthService authService, SessionAuthenticationStrategy loginSessionAuthenticationStrategy,
                          SecurityContextRepository securityContextRepository,
                          CookieCsrfTokenRepository csrfTokenRepository, Clock clock) {
        this.authService = authService;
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
        AuthService.LoginResult result = authService.login(body.email(), body.password(), ClientInfo.from(request));
        KitListoPrincipal principal = result.principal();

        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority(principal.role().authority())));
        sessionStrategy.onAuthentication(authentication, request, response); // nuevo id de sesion + rota CSRF
        SecurityContext context = holderStrategy.createEmptyContext();
        context.setAuthentication(authentication);
        holderStrategy.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        request.getSession().setAttribute(SessionAttributes.CREATED_AT, clock.millis());

        // Fuerza la emision de la cookie XSRF-TOKEN rotada en esta misma respuesta.
        ((CsrfToken) request.getAttribute(CsrfToken.class.getName())).getToken();
        return result.me();
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Usuario, librería y rol de la sesión actual")
    public ResponseEntity<MeResponse> me(@AuthenticationPrincipal KitListoPrincipal principal,
                                         HttpServletRequest request) {
        ActiveMembership membership = (ActiveMembership) request.getAttribute(SessionAttributes.ACTIVE_MEMBERSHIP);
        return authService.me(principal, membership)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(401).build());
    }

    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Cierra la sesión (requiere X-XSRF-TOKEN)")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal KitListoPrincipal principal,
                                       HttpServletRequest request,
                                       HttpServletResponse response) {
        authService.auditLogout(principal, ClientInfo.from(request));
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
