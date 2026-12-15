package com.kitlisto.orders;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
class JdbcCommissionQueries implements CommissionQueries {

    private static final String COUNTED = " p.commission_rate IS NOT NULL AND p.status = 'APPROVED' "
            + "AND p.approved_at >= :from AND p.approved_at < :to ";

    private final JdbcClient jdbc;
    private final CommissionPolicy policy;

    JdbcCommissionQueries(JdbcClient jdbc, CommissionPolicy policy) {
        this.jdbc = jdbc;
        this.policy = policy;
    }

    @Override
    public BigDecimal currentRate() {
        return policy.rate();
    }

    @Override
    public List<AccountCommission> byAccount(Instant from, Instant to) {
        requireTransaction();
        return jdbc.sql("SELECT p.tenant_id, t.name, t.plan, count(*) AS payments, sum(p.amount) AS collected, "
                        + "sum(p.commission_amount) AS commission FROM order_payment p "
                        + "LEFT JOIN tenant t ON t.id = p.tenant_id WHERE" + COUNTED
                        + "GROUP BY p.tenant_id, t.name, t.plan ORDER BY commission DESC, t.name")
                .param("from", from.atOffset(ZoneOffset.UTC)).param("to", to.atOffset(ZoneOffset.UTC))
                .query((rs, n) -> new AccountCommission(rs.getObject("tenant_id", UUID.class), rs.getString("name"),
                        rs.getString("plan"), rs.getInt("payments"), rs.getBigDecimal("collected"),
                        rs.getBigDecimal("commission")))
                .list();
    }

    @Override
    public Totals forTenant(UUID tenantId, Instant from, Instant to) {
        requireTransaction();
        return jdbc.sql("SELECT count(*) AS payments, coalesce(sum(p.amount), 0) AS collected, "
                        + "coalesce(sum(p.commission_amount), 0) AS commission FROM order_payment p "
                        + "WHERE p.tenant_id = :tenant AND" + COUNTED)
                .param("tenant", tenantId).param("from", from.atOffset(ZoneOffset.UTC))
                .param("to", to.atOffset(ZoneOffset.UTC))
                .query((rs, n) -> new Totals(rs.getInt("payments"), rs.getBigDecimal("collected"),
                        rs.getBigDecimal("commission")))
                .single();
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("CommissionQueries requiere la transaccion de quien llama");
        }
    }
}
