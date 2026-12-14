package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantDirectory;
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
}
