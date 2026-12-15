package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.RlsSession;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;
import java.util.UUID;

@Component
class JdbcRlsSession implements RlsSession {

    private final JdbcClient jdbc;

    JdbcRlsSession(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void bindTenant(UUID tenantId, UUID userId) {
        requireTransaction();
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId requerido");
        }
        jdbc.sql("SELECT set_config('app.tenant_id', ?, true), set_config('app.user_id', ?, true)")
                .param(tenantId.toString())
                .param(userId == null ? "" : userId.toString())
                .query().singleRow();
    }

    @Override
    public void bindUser(UUID userId) {
        requireTransaction();
        if (userId == null) {
            throw new IllegalArgumentException("userId requerido");
        }
        jdbc.sql("SELECT set_config('app.user_id', ?, true)").param(userId.toString()).query().singleRow();
    }

    @Override
    public void bindOrVerifyTenant(UUID tenantId, UUID userId) {
        requireTransaction();
        String[] current = jdbc.sql("SELECT coalesce(current_setting('app.tenant_id', true), ''), "
                        + "coalesce(current_setting('app.user_id', true), '')")
                .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2)}).single();
        boolean unbound = current[0].isEmpty() && current[1].isEmpty();
        if (unbound) {
            bindTenant(tenantId, userId);
            return;
        }
        if (!tenantId.toString().equals(current[0]) || (userId != null && !userId.toString().equals(current[1]))) {
            throw new IllegalStateException("La transaccion en curso ya esta fijada a otro tenant o usuario");
        }
    }

    @Override
    public void bindMarketplace() {
        requireTransaction();
        // Primera sentencia: la transaccion no puede escribir aunque una politica lo permitiera.
        jdbc.sql("SET TRANSACTION READ ONLY").update();
        jdbc.sql("SELECT set_config('app.marketplace', 'on', true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', '', true)").query().singleRow();
    }

    @Override
    public void bindOrderToken(String tokenHash) {
        requireTransaction();
        if (tokenHash == null || !tokenHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Hash de enlace invalido");
        }
        jdbc.sql("SET TRANSACTION READ ONLY").update();
        jdbc.sql("SELECT set_config('app.order_token_hash', ?, true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', '', true)").param(tokenHash).query().singleRow();
    }

    @Override
    public void bindOrderLookup(String code) {
        requireTransaction();
        if (code == null || !code.matches("KL-[0-9A-F]{8}")) {
            throw new IllegalArgumentException("Codigo de pedido invalido");
        }
        jdbc.sql("SET TRANSACTION READ ONLY").update();
        jdbc.sql("SELECT set_config('app.order_lookup_code', ?, true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', '', true)").param(code).query().singleRow();
    }

    @Override
    public void bindInquiryToken(String tokenHash) {
        requireTransaction();
        if (tokenHash == null || !tokenHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Hash de enlace invalido");
        }
        jdbc.sql("SET TRANSACTION READ ONLY").update();
        jdbc.sql("SELECT set_config('app.inquiry_token_hash', ?, true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', '', true)").param(tokenHash).query().singleRow();
    }

    @Override
    public void bindInquiryLookup(String email) {
        requireTransaction();
        if (email == null || email.isBlank() || email.length() > 254 || !email.equals(email.strip().toLowerCase())) {
            throw new IllegalArgumentException("Email de busqueda invalido");
        }
        jdbc.sql("SET TRANSACTION READ ONLY").update();
        jdbc.sql("SELECT set_config('app.inquiry_lookup_email', ?, true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', '', true)").param(email).query().singleRow();
    }

    @Override
    public void bindMaintenance() {
        requireTransaction();
        jdbc.sql("SET TRANSACTION READ ONLY").update();
        jdbc.sql("SELECT set_config('app.maintenance', 'on', true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', '', true)").query().singleRow();
    }

    @Override
    public void bindPlatformAdmin(UUID adminUserId) {
        requireTransaction();
        if (adminUserId == null) {
            throw new IllegalArgumentException("adminUserId requerido");
        }
        jdbc.sql("SELECT set_config('app.platform_admin', 'on', true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', ?, true)").param(adminUserId.toString()).query().singleRow();
    }

    @Override
    public void bindInvitationToken(String tokenHash) {
        requireTransaction();
        if (tokenHash == null || !tokenHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Hash de enlace invalido");
        }
        jdbc.sql("SELECT set_config('app.invitation_token_hash', ?, true), set_config('app.tenant_id', '', true), "
                + "set_config('app.user_id', '', true)").param(tokenHash).query().singleRow();
    }

    @Override
    public boolean platformAdminBound() {
        requireTransaction();
        return "on".equals(jdbc.sql("SELECT coalesce(current_setting('app.platform_admin', true), '')")
                .query(String.class).single());
    }

    @Override
    public Optional<UUID> currentTenant() {
        requireTransaction();
        String value = jdbc.sql("SELECT coalesce(current_setting('app.tenant_id', true), '')")
                .query(String.class).single();
        return value.isEmpty() ? Optional.empty() : Optional.of(UUID.fromString(value));
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("El contexto RLS solo puede fijarse dentro de una transaccion");
        }
    }
}
