package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.PlatformTransactions;
import com.kitlisto.tenancy.RlsSession;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Component
class JdbcPlatformTransactions implements PlatformTransactions {

    private final DataSourceTransactionManager transactionManager;
    private final RlsSession rls;

    JdbcPlatformTransactions(DataSourceTransactionManager transactionManager, RlsSession rls) {
        this.transactionManager = transactionManager;
        this.rls = rls;
    }

    @Override
    public <T> T asPlatformAdmin(UUID adminUserId, Supplier<T> work) {
        return run(false, r -> r.bindPlatformAdmin(adminUserId), work);
    }

    @Override
    public <T> T readAsPlatformAdmin(UUID adminUserId, Supplier<T> work) {
        return run(true, r -> r.bindPlatformAdmin(adminUserId), work);
    }

    @Override
    public <T> T withInvitationToken(String tokenHash, Supplier<T> work) {
        return run(false, r -> r.bindInvitationToken(tokenHash), work);
    }

    private <T> T run(boolean readOnly, Consumer<RlsSession> bind, Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Las transacciones de plataforma no se unen a una transaccion existente");
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(readOnly);
        return template.execute(status -> {
            bind.accept(rls);
            return work.get();
        });
    }
}
