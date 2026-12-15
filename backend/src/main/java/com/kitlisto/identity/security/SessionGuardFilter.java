package com.kitlisto.identity.security;

import com.kitlisto.identity.user.UserRepository;
import com.kitlisto.tenancy.ActiveMembership;
import com.kitlisto.tenancy.MembershipDirectory;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * Guarda de sesion por solicitud:
 * <ol>
 *   <li>Vida absoluta de 12 h: compara el atributo {@code createdAt} (fijado al login) con el Clock.
 *       La inactividad de 30 min la aplica Spring Session (maxInactiveInterval).</li>
 *   <li>Revalida usuario activo y membresia vigente (libreria no suspendida, mismo usuario/tenant, mismo rol).
 *       Si algo cambio, invalida la sesion y la solicitud sigue como anonima (protegidos responden 401).</li>
 *   <li>Publica el TenantContext del hilo (siempre se limpia en finally).</li>
 * </ol>
 * Sesion de admin de plataforma (6a): vida absoluta de 8 h (la inactividad de 15 min se fija al login), usuario activo
 * con platform_role y, si la sesion ya paso el segundo factor, que siga activo. No hay TenantContext.
 */
final class SessionGuardFilter extends OncePerRequestFilter {

    static final String CREATED_AT_ATTRIBUTE = SessionAttributes.CREATED_AT;
    static final String MEMBERSHIP_REQUEST_ATTRIBUTE = SessionAttributes.ACTIVE_MEMBERSHIP;
    static final Duration ABSOLUTE_LIFETIME = Duration.ofHours(12);
    static final Duration ADMIN_ABSOLUTE_LIFETIME = Duration.ofHours(8);

    private static final Logger log = LoggerFactory.getLogger(SessionGuardFilter.class);

    private final Clock clock;
    private final MembershipDirectory memberships;
    private final UserRepository users;

    SessionGuardFilter(Clock clock, MembershipDirectory memberships, UserRepository users) {
        this.clock = clock;
        this.memberships = memberships;
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof PlatformAdminPrincipal admin) {
            HttpSession session = request.getSession(false);
            if (session == null || isPastLifetime(session, ADMIN_ABSOLUTE_LIFETIME)) {
                reject(request, session, "absolute_lifetime");
            } else if (!users.isActivePlatformAdmin(admin.userId(), admin.mfaVerified())) {
                reject(request, session, "admin_changed");
            }
            chain.doFilter(request, response);
            return;
        }
        if (authentication == null || !(authentication.getPrincipal() instanceof KitListoPrincipal principal)) {
            chain.doFilter(request, response);
            return;
        }

        HttpSession session = request.getSession(false);
        if (session == null || isPastLifetime(session, ABSOLUTE_LIFETIME)) {
            reject(request, session, "absolute_lifetime");
            chain.doFilter(request, response);
            return;
        }
        Optional<ActiveMembership> membership = users.isActive(principal.userId())
                ? memberships.findActive(principal.userId(), principal.membershipId(), principal.tenantId())
                : Optional.empty();
        if (membership.isEmpty() || membership.get().role() != principal.role()) {
            reject(request, session, "membership_changed");
            chain.doFilter(request, response);
            return;
        }

        request.setAttribute(MEMBERSHIP_REQUEST_ATTRIBUTE, membership.get());
        TenantContextHolder.set(new TenantContext(principal.userId(), principal.tenantId(),
                principal.membershipId(), principal.role()));
        try {
            chain.doFilter(request, response);
        } finally {
            TenantContextHolder.clear();
        }
    }

    private boolean isPastLifetime(HttpSession session, Duration lifetime) {
        Object created = session.getAttribute(CREATED_AT_ATTRIBUTE);
        if (!(created instanceof Long createdAt)) {
            return true; // sesion sin createdAt: no confiable
        }
        return clock.millis() - createdAt > lifetime.toMillis();
    }

    private void reject(HttpServletRequest request, HttpSession session, String reason) {
        log.info("Sesion invalidada ({})", reason);
        SecurityContextHolder.clearContext();
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException alreadyInvalid) {
                // nada que hacer
            }
        }
        request.removeAttribute(MEMBERSHIP_REQUEST_ATTRIBUTE);
    }
}
