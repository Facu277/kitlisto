package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.ActiveMembership;
import com.kitlisto.tenancy.MembershipDirectory;
import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.TenantKind;
import com.kitlisto.tenancy.TenantRole;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
class JdbcMembershipDirectory implements MembershipDirectory {

    private static final String SELECT = """
            SELECT m.id AS membership_id, m.user_id, m.tenant_id, m.role, t.name AS tenant_name, t.slug AS tenant_slug,
                   t.kind AS tenant_kind, t.status AS tenant_status
              FROM tenant_membership m
              JOIN tenant t ON t.id = m.tenant_id
             WHERE m.user_id = ? AND t.status <> 'SUSPENDED'
            """;

    private static final RowMapper<ActiveMembership> MAPPER = (rs, n) -> new ActiveMembership(
            rs.getObject("membership_id", UUID.class), rs.getObject("user_id", UUID.class),
            rs.getObject("tenant_id", UUID.class), rs.getString("tenant_name"), rs.getString("tenant_slug"),
            TenantRole.valueOf(rs.getString("role")), TenantKind.valueOf(rs.getString("tenant_kind")),
            rs.getString("tenant_status"));

    private final JdbcClient jdbc;
    private final RlsSession rls;

    JdbcMembershipDirectory(JdbcClient jdbc, RlsSession rls) {
        this.jdbc = jdbc;
        this.rls = rls;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ActiveMembership> findActiveByUser(UUID userId) {
        rls.bindUser(userId);
        return jdbc.sql(SELECT + " ORDER BY m.created_at, m.id LIMIT 1")
                .param(userId)
                .query(MAPPER)
                .optional();
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Optional<String> ownerEmail(UUID tenantId) {
        return jdbc.sql("SELECT u.email FROM tenant_membership m JOIN app_user u ON u.id = m.user_id "
                        + "WHERE m.tenant_id = ? AND m.role = 'BOOKSTORE_OWNER' AND u.status = 'ACTIVE'")
                .param(tenantId).query(String.class).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ActiveMembership> findActive(UUID userId, UUID membershipId, UUID tenantId) {
        rls.bindUser(userId);
        return jdbc.sql(SELECT + " AND m.id = ? AND m.tenant_id = ?")
                .param(userId).param(membershipId).param(tenantId)
                .query(MAPPER)
                .optional();
    }
}
