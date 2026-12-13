package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantRole;
import com.kitlisto.tenancy.TenantTransactional;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantTransactionInterceptorTest {

    @TenantTransactional(readOnly = true)
    static class Sample {
        public String read() {
            return "ok";
        }
    }

    private final List<String> events = new ArrayList<>();
    private final PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
    private final RlsSession rls = mock(RlsSession.class);

    @SuppressWarnings("unchecked")
    private TenantTransactionInterceptor interceptor() throws Exception {
        when(tm.getTransaction(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            TransactionDefinition def = inv.getArgument(0);
            events.add("begin(readOnly=" + def.isReadOnly() + ")");
            return new SimpleTransactionStatus();
        });
        org.mockito.Mockito.doAnswer(inv -> events.add("commit")).when(tm).commit(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(inv -> events.add("rollback")).when(tm).rollback(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(inv -> events.add("bind")).when(rls)
                .bindTenant(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        ObjectProvider<PlatformTransactionManager> tmProvider = mock(ObjectProvider.class);
        ObjectProvider<RlsSession> rlsProvider = mock(ObjectProvider.class);
        when(tmProvider.getObject()).thenReturn(tm);
        when(rlsProvider.getObject()).thenReturn(rls);
        return new TenantTransactionInterceptor(tmProvider, rlsProvider);
    }

    private MethodInvocation invocation(Object result, Throwable failure) throws Throwable {
        MethodInvocation invocation = mock(MethodInvocation.class);
        when(invocation.getMethod()).thenReturn(Sample.class.getMethod("read"));
        when(invocation.getThis()).thenReturn(new Sample());
        if (failure != null) {
            when(invocation.proceed()).thenAnswer(inv -> {
                events.add("proceed");
                throw failure;
            });
        } else {
            when(invocation.proceed()).thenAnswer(inv -> {
                events.add("proceed");
                return result;
            });
        }
        return invocation;
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void withoutTenantContextFailsBeforeTouchingTheTransactionManagerOrDatabase() throws Throwable {
        TenantTransactionInterceptor interceptor = interceptor();

        assertThatThrownBy(() -> interceptor.invoke(invocation("x", null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(events).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(rls);
    }

    @Test
    void bindsRlsAsTheFirstStatementInsideTheTransactionThenProceeds() throws Throwable {
        UUID tenant = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        TenantContextHolder.set(new TenantContext(user, tenant, UUID.randomUUID(), TenantRole.BOOKSTORE_OWNER));

        Object result = interceptor().invoke(invocation("resultado", null));

        assertThat(result).isEqualTo("resultado");
        assertThat(events).containsExactly("begin(readOnly=true)", "bind", "proceed", "commit");
        verify(rls).bindTenant(tenant, user);
    }

    @Test
    void rollsBackAndRethrowsTheOriginalException() throws Throwable {
        TenantContextHolder.set(new TenantContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                TenantRole.BOOKSTORE_STAFF));
        IllegalArgumentException boom = new IllegalArgumentException("boom");

        assertThatThrownBy(() -> interceptor().invoke(invocation(null, boom))).isSameAs(boom);
        assertThat(events).containsExactly("begin(readOnly=true)", "bind", "proceed", "rollback");
    }
}
