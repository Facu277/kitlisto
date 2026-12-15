package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantDirectory;
import com.kitlisto.tenancy.TenantPlan;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
class JdbcTenantDirectory implements TenantDirectory {

    private final JdbcClient jdbc;

    JdbcTenantDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isActiveTenantVerified() {
        UUID tenantId = TenantContextHolder.require().tenantId();
        return jdbc.sql("SELECT status FROM tenant WHERE id = ? FOR SHARE")
                .param(tenantId).query(String.class).optional()
                .map("VERIFIED"::equals).orElse(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public TenantPlan plan(UUID tenantId) {
        return jdbc.sql("SELECT plan FROM tenant WHERE id = ?").param(tenantId).query(String.class).optional()
                .map(TenantPlan::valueOf).orElse(TenantPlan.BASICO);
    }
}
