package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.RlsSession;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Limite transaccional del portal publico: transaccion nueva de solo lectura en modo marketplace (sin tenant ni
 * usuario, aunque haya sesion). Nunca se une a otra transaccion: mezclar el modo publico con un tenant abriria
 * lecturas cruzadas dentro de un caso de uso de tenant.
 */
final class MarketplaceTransactionInterceptor implements MethodInterceptor {

    private final ObjectProvider<? extends PlatformTransactionManager> transactionManager;
    private final ObjectProvider<RlsSession> rlsSession;

    MarketplaceTransactionInterceptor(ObjectProvider<? extends PlatformTransactionManager> transactionManager,
                                      ObjectProvider<RlsSession> rlsSession) {
        this.transactionManager = transactionManager;
        this.rlsSession = rlsSession;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("La lectura publica no puede unirse a una transaccion existente");
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager.getObject());
        template.setReadOnly(true);
        RlsSession rls = rlsSession.getObject();
        try {
            return template.execute(status -> {
                rls.bindMarketplace();
                try {
                    return invocation.proceed();
                } catch (Throwable ex) {
                    throw new WrappedThrowable(ex);
                }
            });
        } catch (WrappedThrowable wrapped) {
            throw wrapped.getCause();
        }
    }

    private static final class WrappedThrowable extends RuntimeException {
        WrappedThrowable(Throwable cause) {
            super(cause);
        }
    }
}
