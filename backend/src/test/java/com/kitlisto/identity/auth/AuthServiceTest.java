package com.kitlisto.identity.auth;

import com.kitlisto.identity.security.KitListoPrincipal;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.audit.AuditPseudonymizer;
import com.kitlisto.identity.ratelimit.LoginRateLimiter;
import com.kitlisto.identity.user.AppUser;
import com.kitlisto.identity.user.UserRepository;
import com.kitlisto.tenancy.ActiveMembership;
import com.kitlisto.tenancy.MembershipDirectory;
import com.kitlisto.tenancy.TenantKind;
import com.kitlisto.tenancy.TenantRole;
import com.kitlisto.testsupport.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    /** Codificador falso y rapido: "{fake}" + texto. Permite contar invocaciones a matches(). */
    static class FakeEncoder implements PasswordEncoder {
        final List<String> matchedHashes = java.util.Collections.synchronizedList(new ArrayList<>());
        boolean upgrade;

        @Override
        public String encode(CharSequence raw) {
            return "{fake}" + raw;
        }

        @Override
        public boolean matches(CharSequence raw, String encoded) {
            matchedHashes.add(encoded);
            return encoded.equals("{fake}" + raw);
        }

        @Override
        public boolean upgradeEncoding(String encoded) {
            return upgrade;
        }
    }

    private final UserRepository users = mock(UserRepository.class);
    private final MembershipDirectory memberships = mock(MembershipDirectory.class);
    private final AuditLog audit = mock(AuditLog.class);
    private final com.kitlisto.identity.mfa.MfaService mfa = mock(com.kitlisto.identity.mfa.MfaService.class);
    private final AuditPseudonymizer pseudonymizer = value -> "hmac(" + value.length() + ")";
    private final FakeEncoder encoder = new FakeEncoder();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final LoginRateLimiter limiter = new LoginRateLimiter(clock);
    private final ClientInfo client = new ClientInfo("10.0.0.1", "10.0.0.0/24", "JUnit");
    private AuthService service;

    private final UUID userId = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID();
    private final UUID membershipId = UUID.randomUUID();
    private final ActiveMembership membership =
            new ActiveMembership(membershipId, userId, tenantId, "Libreria Test", "libreria-test", TenantRole.BOOKSTORE_OWNER,
                    TenantKind.BOOKSTORE, "VERIFIED");

    @BeforeEach
    void setUp() {
        service = new AuthService(users, memberships, encoder, limiter, audit, pseudonymizer, mfa);
        encoder.matchedHashes.clear(); // descarta el uso del constructor (hash ficticio)
    }

    private AppUser user(String status) {
        return new AppUser(userId, "ana@example.test", "{fake}Secreta-123", "Ana", status);
    }

    @Test
    void successReturnsPrincipalWithOnlyIdsAndRoleAndAuditsWithTenant() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        when(memberships.findActiveByUser(userId)).thenReturn(Optional.of(membership));

        AuthService.LoginResult result = service.login("  ANA@Example.test ", "Secreta-123", client);

        KitListoPrincipal principal = (KitListoPrincipal) result.principal();
        assertThat(principal.userId()).isEqualTo(userId);
        assertThat(principal.tenantId()).isEqualTo(tenantId);
        assertThat(principal.membershipId()).isEqualTo(membershipId);
        assertThat(principal.role()).isEqualTo(TenantRole.BOOKSTORE_OWNER);
        assertThat(result.authority()).isEqualTo("ROLE_BOOKSTORE_OWNER");
        assertThat(result.me().tenant().slug()).isEqualTo("libreria-test");
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().actorType()).isEqualTo(com.kitlisto.audit.ActorType.USER);
        assertThat(event.getValue().action()).isEqualTo("AUTH_LOGIN_SUCCEEDED");
        assertThat(event.getValue().outcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(event.getValue().tenantId()).isEqualTo(tenantId);
        assertThat(event.getValue().metadata()).containsKeys("email_hmac", "ip", "user_agent");
        assertThat(event.getValue().metadata().toString()).doesNotContain("ana@example.test").doesNotContain("Secreta");
    }

    @Test
    void unknownUserStillHashesAgainstDummyAndFailsWithTheSameException() {
        when(users.findByEmail("nadie@example.test")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("nadie@example.test", "lo-que-sea-123", client))
                .isInstanceOf(InvalidCredentialsException.class);
        assertThat(encoder.matchedHashes).hasSize(1);
        assertThat(encoder.matchedHashes.get(0)).startsWith("{fake}"); // hash ficticio
        verify(memberships, never()).findActiveByUser(any());
    }

    @Test
    void wrongPasswordInactiveUserAndNoMembershipAreIndistinguishable() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        Throwable wrongPassword = catchLogin("ana@example.test", "incorrecta-123");

        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("DISABLED")));
        Throwable inactive = catchLogin("ana@example.test", "Secreta-123");

        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        when(memberships.findActiveByUser(userId)).thenReturn(Optional.empty());
        Throwable noMembership = catchLogin("ana@example.test", "Secreta-123");

        for (Throwable t : List.of(wrongPassword, inactive, noMembership)) {
            assertThat(t).isExactlyInstanceOf(InvalidCredentialsException.class);
            assertThat(t.getMessage()).isEqualTo("Credenciales inválidas");
        }
    }

    private Throwable catchLogin(String email, String password) {
        try {
            service.login(email, password, client);
            return null;
        } catch (RuntimeException ex) {
            return ex;
        }
    }

    @Test
    void failuresAreAuditedWithoutTenantAndWithoutPlainEmail() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        catchLogin("ana@example.test", "incorrecta-123");

        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).recordIndependent(event.capture());
        assertThat(event.getValue().actorType()).as("fallo de login: aun no autenticado").isEqualTo(com.kitlisto.audit.ActorType.GUEST);
        assertThat(event.getValue().action()).isEqualTo("AUTH_LOGIN_FAILED");
        assertThat(event.getValue().outcome()).isEqualTo(AuditOutcome.FAILURE);
        assertThat(event.getValue().tenantId()).isNull();
        assertThat(event.getValue().actorUserId()).isEqualTo(userId);
        assertThat(event.getValue().metadata().toString()).doesNotContain("ana@example.test").doesNotContain("incorrecta");
    }

    @Test
    void sixthAttemptIsBlockedEvenWithTheCorrectPassword() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        when(memberships.findActiveByUser(userId)).thenReturn(Optional.of(membership));
        for (int i = 0; i < 5; i++) {
            assertThat(catchLogin("ana@example.test", "incorrecta-123")).isInstanceOf(InvalidCredentialsException.class);
        }
        encoder.matchedHashes.clear();

        Throwable blocked = catchLogin("ana@example.test", "Secreta-123");

        assertThat(blocked).isInstanceOf(TooManyAttemptsException.class);
        assertThat(((TooManyAttemptsException) blocked).retryAfterSeconds()).isPositive();
        assertThat(encoder.matchedHashes).as("un intento bloqueado no gasta hashing").isEmpty();
        ArgumentCaptor<AuditEvent> events = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit, org.mockito.Mockito.times(6)).recordIndependent(events.capture());
        assertThat(events.getAllValues().get(5).action()).isEqualTo("AUTH_LOGIN_BLOCKED");
        assertThat(events.getAllValues().get(5).outcome()).isEqualTo(AuditOutcome.DENIED);
    }

    @Test
    void blockAppliesToNonexistentAccountsToo() {
        when(users.findByEmail("fantasma@example.test")).thenReturn(Optional.empty());
        for (int i = 0; i < 5; i++) {
            catchLogin("fantasma@example.test", "incorrecta-123");
        }
        assertThat(catchLogin("fantasma@example.test", "incorrecta-123")).isInstanceOf(TooManyAttemptsException.class);
    }

    @Test
    void successResetsAccountFailures() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        when(memberships.findActiveByUser(userId)).thenReturn(Optional.of(membership));
        for (int i = 0; i < 4; i++) {
            catchLogin("ana@example.test", "incorrecta-123");
        }
        assertThat(catchLogin("ana@example.test", "Secreta-123")).isNull();
        for (int i = 0; i < 4; i++) {
            assertThat(catchLogin("ana@example.test", "incorrecta-123")).isInstanceOf(InvalidCredentialsException.class);
        }
    }

    @Test
    void rehashesThePasswordWhenTheEncoderAsksForAnUpgrade() {
        encoder.upgrade = true;
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        when(memberships.findActiveByUser(userId)).thenReturn(Optional.of(membership));

        service.login("ana@example.test", "Secreta-123", client);

        verify(users).updatePasswordHash(eq(userId), eq("{fake}Secreta-123"));
    }

    @Test
    void doesNotRehashWhenNoUpgradeIsNeeded() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        when(memberships.findActiveByUser(userId)).thenReturn(Optional.of(membership));

        service.login("ana@example.test", "Secreta-123", client);

        verify(users, never()).updatePasswordHash(any(), any());
    }

    @Test
    void anAuditFailureDoesNotChangeTheAuthenticationOutcome() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        org.mockito.Mockito.doThrow(new IllegalStateException("db caida")).when(audit).recordIndependent(any());

        assertThat(catchLogin("ana@example.test", "incorrecta-123")).isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void manyBlockedAttemptsProduceASingleBlockedAuditRow() {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        for (int i = 0; i < 5; i++) {
            catchLogin("ana@example.test", "incorrecta-123");
        }
        for (int i = 0; i < 25; i++) {
            assertThat(catchLogin("ana@example.test", "incorrecta-123")).isInstanceOf(TooManyAttemptsException.class);
        }

        ArgumentCaptor<AuditEvent> events = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit, org.mockito.Mockito.times(6)).recordIndependent(events.capture());
        assertThat(events.getAllValues().stream().filter(e -> e.action().equals("AUTH_LOGIN_BLOCKED")).count()).isEqualTo(1);
    }

    @Test
    void fiftyParallelLoginsOnOneAccountVerifyAtMostFivePasswords() throws Exception {
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        int threads = 50;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<Throwable>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return catchLogin("ana@example.test", "incorrecta-123");
            }));
        }
        start.countDown();
        int rateLimited = 0;
        int invalid = 0;
        for (java.util.concurrent.Future<Throwable> result : results) {
            Throwable t = result.get();
            if (t instanceof TooManyAttemptsException) {
                rateLimited++;
            } else if (t instanceof InvalidCredentialsException) {
                invalid++;
            }
        }
        pool.shutdown();

        assertThat(encoder.matchedHashes.stream().filter(h -> h.equals("{fake}Secreta-123")).count())
                .as("verificaciones contra el hash real").isLessThanOrEqualTo(5);
        assertThat(invalid).isLessThanOrEqualTo(5);
        assertThat(invalid + rateLimited).isEqualTo(threads);
    }

    @Test
    void rehashHappensOnlyAfterTheFullLoginSucceeds() {
        encoder.upgrade = true;
        when(users.findByEmail("ana@example.test")).thenReturn(Optional.of(user("ACTIVE")));
        when(memberships.findActiveByUser(userId)).thenReturn(Optional.empty());

        assertThat(catchLogin("ana@example.test", "Secreta-123")).isInstanceOf(InvalidCredentialsException.class);

        verify(users, never()).updatePasswordHash(any(), any());
    }

    @Test
    void whenAllHashingSlotsAreBusyTheNextLoginFailsFastWithBusyAndReleasesItsReservation() throws Exception {
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch occupied = new java.util.concurrent.CountDownLatch(AuthService.MAX_CONCURRENT_HASHES);
        PasswordEncoder blocking = new FakeEncoder() {
            @Override
            public boolean matches(CharSequence raw, String encoded) {
                occupied.countDown();
                try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return false;
            }
        };
        AuthService busyService = new AuthService(users, memberships, blocking, new LoginRateLimiter(clock), audit, pseudonymizer, mfa);
        when(users.findByEmail(any())).thenReturn(Optional.empty());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(AuthService.MAX_CONCURRENT_HASHES);
        for (int i = 0; i < AuthService.MAX_CONCURRENT_HASHES; i++) {
            String email = "u" + i + "@example.test";
            pool.submit(() -> {
                try {
                    busyService.login(email, "x", new ClientInfo("10.0.0." + email.hashCode(), "10.0.0.0/24", "JUnit"));
                } catch (RuntimeException expected) {
                    // InvalidCredentials al liberar
                }
            });
        }
        assertThat(occupied.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        long start = System.nanoTime();
        assertThatThrownBy(() -> busyService.login("otro@example.test", "x", client)).isInstanceOf(AuthBusyException.class);
        long millis = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertThat(millis).as("espera corta, no encola solicitudes").isLessThan(2_000);
        release.countDown();
        pool.shutdown();
        pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);
    }
}
