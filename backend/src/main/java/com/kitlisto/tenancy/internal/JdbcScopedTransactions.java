package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.ScopedTransactions;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Component
class JdbcScopedTransactions implements ScopedTransactions {

    private final DataSourceTransactionManager transactionManager;
    private final RlsSession rls;

    JdbcScopedTransactions(DataSourceTransactionManager transactionManager, RlsSession rls) {
        this.transactionManager = transactionManager;
        this.rls = rls;
    }

    @Override
    public <T> T inTenant(UUID tenantId, Supplier<T> work) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId requerido");
        }
        return run(false, r -> r.bindTenant(tenantId, null), work);
    }

    @Override
    public <T> T withOrderToken(String tokenHash, Supplier<T> work) {
        return run(true, r -> r.bindOrderToken(tokenHash), work);
    }

    @Override
    public <T> T withOrderCode(String code, Supplier<T> work) {
        return run(true, r -> r.bindOrderLookup(code), work);
    }

    @Override
    public <T> T withInquiryToken(String tokenHash, Supplier<T> work) {
        return run(true, r -> r.bindInquiryToken(tokenHash), work);
    }

    @Override
    public <T> T withInquiryEmail(String email, Supplier<T> work) {
        return run(true, r -> r.bindInquiryLookup(email), work);
    }

    @Override
    public <T> T forMaintenance(Supplier<T> work) {
        return run(true, RlsSession::bindMaintenance, work);
    }

    @Override
    public UUID requireBoundTenant() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Se requiere una transaccion fijada a un tenant");
        }
        return rls.currentTenant()
                .orElseThrow(() -> new IllegalStateException("La transaccion no esta fijada a un tenant"));
    }

    private <T> T run(boolean readOnly, Consumer<RlsSession> bind, Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Las transacciones de sistema no se unen a una transaccion existente");
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(readOnly);
        return template.execute(status -> {
            bind.accept(rls);
            return work.get();
        });
    }
}
