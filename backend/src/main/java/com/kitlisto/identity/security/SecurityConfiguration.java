package com.kitlisto.identity.security;

import com.kitlisto.identity.user.UserRepository;
import com.kitlisto.tenancy.MembershipDirectory;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

import java.time.Clock;
import java.util.List;

/**
 * Cadena de seguridad (deny-by-default). Decisiones:
 * <ul>
 *   <li>Publicos: GET /actuator/health, GET /api/v1/auth/csrf, POST /api/v1/auth/login. Todo lo demas autenticado
 *       en /api/v1/** (mas {@code @PreAuthorize} en cada metodo) y {@code anyRequest().denyAll()}.</li>
 *   <li>Escrituras del catalogo solo para BOOKSTORE_OWNER ya a nivel de URL (403 antes de validar el cuerpo
 *       o buscar el recurso); {@code @PreAuthorize} lo repite como defensa en profundidad.</li>
 *   <li>{@code /api/v1/bookstore/**} solo roles de libreria; {@code /api/v1/institutions/**} solo INSTITUTION_ADMIN.</li>
 *   <li>{@code /api/v1/admin/**} solo PLATFORM_ADMIN con segundo factor; el admin no entra a ninguna area de tenant.</li>
 *   <li>CSRF con {@code csrf.spa()} (cookie XSRF-TOKEN legible, cabecera X-XSRF-TOKEN, BREACH) sin exenciones.</li>
 *   <li>Sin formLogin/httpBasic/logout/cors/requestCache de Spring: el login JSON y el logout son propios.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfiguration {

    static final String SESSION_COOKIE = "KL_SESSION";
    static final String SESSION_COOKIE_DEMO = "__Host-KL_SESSION";
    static final String CSRF_COOKIE = "XSRF-TOKEN";
    static final String CSRF_COOKIE_DEMO = "__Host-XSRF-TOKEN";
    static final String CSP = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'";

    private final boolean demo;

    SecurityConfiguration(Environment environment) {
        this.demo = environment.acceptsProfiles(Profiles.of("demo"));
    }

    @Bean
    CookieSerializer cookieSerializer() {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName(demo ? SESSION_COOKIE_DEMO : SESSION_COOKIE);
        serializer.setUseHttpOnlyCookie(true);
        serializer.setUseSecureCookie(demo); // __Host- exige Secure
        serializer.setCookiePath("/");       // __Host- exige Path=/
        serializer.setSameSite("Lax");
        serializer.setCookieMaxAge(-1);      // cookie de sesion: sin Max-Age
        // Sin domainName: cookie atada al host exacto (requisito de __Host-).
        return serializer;
    }

    @Bean
    CookieCsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieName(demo ? CSRF_COOKIE_DEMO : CSRF_COOKIE); // __Host-: Secure, Path=/, sin Domain
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> {
            cookie.sameSite("Lax");
            if (demo) {
                cookie.secure(true);
            }
        });
        return repository;
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** Estrategia de login: nuevo id de sesion (anti-fijacion) + rotacion del token CSRF. */
    @Bean
    SessionAuthenticationStrategy loginSessionAuthenticationStrategy(CookieCsrfTokenRepository csrfTokenRepository) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(csrfTokenRepository)));
    }

    @Bean
    SessionGuardFilter sessionGuardFilter(Clock clock, MembershipDirectory memberships, UserRepository users) {
        return new SessionGuardFilter(clock, memberships, users);
    }

    @Bean
    FetchMetadataFilter fetchMetadataFilter() {
        return new FetchMetadataFilter();
    }

    @Bean
    ForbiddenTenantParametersFilter forbiddenTenantParametersFilter() {
        return new ForbiddenTenantParametersFilter();
    }

    // Los filtros de la cadena no deben registrarse ademas como filtros de servlet.
    @Bean
    FilterRegistrationBean<SessionGuardFilter> sessionGuardRegistration(SessionGuardFilter filter) {
        FilterRegistrationBean<SessionGuardFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    FilterRegistrationBean<FetchMetadataFilter> fetchMetadataRegistration(FetchMetadataFilter filter) {
        FilterRegistrationBean<FetchMetadataFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    FilterRegistrationBean<ForbiddenTenantParametersFilter> forbiddenParamsRegistration(
            ForbiddenTenantParametersFilter filter) {
        FilterRegistrationBean<ForbiddenTenantParametersFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SessionGuardFilter sessionGuard,
                                            ForbiddenTenantParametersFilter forbiddenParameters,
                                            FetchMetadataFilter fetchMetadata,
                                            SecurityContextRepository securityContextRepository,
                                            CookieCsrfTokenRepository csrfTokenRepository,
                                            @Value("${springdoc.api-docs.enabled:false}") boolean apiDocsEnabled)
            throws Exception {
        http
                .csrf(csrf -> csrf.spa().csrfTokenRepository(csrfTokenRepository))
                .cors(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .securityContext(context -> context.securityContextRepository(securityContextRepository))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(new ProblemAuthenticationEntryPoint())
                        .accessDeniedHandler(new ProblemAccessDeniedHandler()))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CSP))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .crossOriginResourcePolicy(corp -> corp.policy(CrossOriginResourcePolicy.SAME_ORIGIN))
                        .frameOptions(frame -> frame.deny()))
                .authorizeHttpRequests(auth -> {
                    // El despacho de error (500, etc.) responde Problem Details; /error directo cae en denyAll.
                    auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/actuator/health").permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll();
                    // Portal publico (4c): solo lectura anonima; el resto de los metodos cae en deny-by-default.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/marketplace/**").permitAll();
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll();
                    // Pedidos de compradores invitados (5a): con CSRF y limite por IP; el enlace privado autoriza.
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/orders", "/api/v1/orders/current/cancel",
                            "/api/v1/orders/current/payments", "/api/v1/orders/current/payments/*/resolve",
                            "/api/v1/orders/link-resend", "/api/v1/orders/current/messages",
                            "/api/v1/orders/current/messages/read", "/api/v1/orders/current/messages/report").permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/orders/current/messages").permitAll();
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/conversations", "/api/v1/conversations/current/messages",
                            "/api/v1/conversations/current/read", "/api/v1/conversations/current/close",
                            "/api/v1/conversations/current/report",
                            "/api/v1/conversations/link-resend").permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/conversations/current").permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/orders/current").permitAll();
                    // Activacion de cuenta por invitacion (6a): el enlace privado (cabecera) autoriza.
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/account/invitations/current").permitAll();
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/account/invitations/current/accept").permitAll();
                    if (apiDocsEnabled) { // solo perfil local (application-local.yml)
                        auth.requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**").permitAll();
                    }
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/bookstore/catalog/**").hasRole("BOOKSTORE_OWNER");
                    auth.requestMatchers(HttpMethod.PATCH, "/api/v1/bookstore/catalog/**").hasRole("BOOKSTORE_OWNER");
                    auth.requestMatchers(HttpMethod.PUT, "/api/v1/bookstore/catalog/**").hasRole("BOOKSTORE_OWNER");
                    auth.requestMatchers(HttpMethod.DELETE, "/api/v1/bookstore/catalog/**").hasRole("BOOKSTORE_OWNER");
                    // Sucursales: el STAFF solo lee (defensa en profundidad ademas de @PreAuthorize).
                    for (HttpMethod write : new HttpMethod[] {HttpMethod.POST, HttpMethod.PATCH, HttpMethod.PUT, HttpMethod.DELETE}) {
                        auth.requestMatchers(write, "/api/v1/bookstore/stores", "/api/v1/bookstore/stores/**",
                                        "/api/v1/bookstore/mappings/**", "/api/v1/bookstore/offers",
                                        "/api/v1/bookstore/offers/**")
                                .hasRole("BOOKSTORE_OWNER");
                    }
                    // Pedidos: confirmar y rechazar solo el propietario; preparar/listo/entregado tambien el STAFF.
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/bookstore/orders/*/confirm",
                            "/api/v1/bookstore/orders/*/reject").hasRole("BOOKSTORE_OWNER");
                    // Admin de plataforma (6a): solo con el segundo factor confirmado; sin acceso a areas de tenant.
                    auth.requestMatchers("/api/v1/admin/**").hasRole(PlatformAdminPrincipal.ROLE);
                    auth.requestMatchers("/api/v1/auth/mfa/**").hasRole(PlatformAdminPrincipal.MFA_SETUP_ROLE);
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated();
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/auth/logout").authenticated();
                    auth.requestMatchers(HttpMethod.POST, "/api/v1/account/password").hasAnyRole(PlatformAdminPrincipal.ROLE,
                            "BOOKSTORE_OWNER", "BOOKSTORE_STAFF", "INSTITUTION_ADMIN");
                    // Cada area solo para su tipo de tenant (ademas de @PreAuthorize en cada metodo).
                    auth.requestMatchers("/api/v1/bookstore/**").hasAnyRole("BOOKSTORE_OWNER", "BOOKSTORE_STAFF");
                    auth.requestMatchers("/api/v1/institutions/**").hasRole("INSTITUTION_ADMIN");
                    // El resto de la API es de cuentas de tenant (una sesion de admin no entra).
                    auth.requestMatchers("/api/v1/**").hasAnyRole("BOOKSTORE_OWNER", "BOOKSTORE_STAFF", "INSTITUTION_ADMIN");
                    auth.anyRequest().denyAll();
                })
                .addFilterAfter(sessionGuard, SecurityContextHolderFilter.class)
                .addFilterAfter(fetchMetadata, HeaderWriterFilter.class)
                .addFilterAfter(forbiddenParameters, FetchMetadataFilter.class);
        return http.build();
    }
}
