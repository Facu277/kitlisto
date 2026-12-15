package com.kitlisto.identity.account;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

/** Invitaciones vistas desde su enlace (modo app.invitation_token_hash: solo la fila de ese hash). */
@Repository
class AccountRepository {

    record Invitation(UUID id, UUID userId, UUID tenantId, String tenantName, String displayName, String email,
                      Instant expiresAt, boolean used, boolean revoked) {
        @Override
        public String toString() {
            return "Invitation[id=" + id + "]";
        }
    }

    private final JdbcClient jdbc;

    AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Bloquea la fila para que dos activaciones simultaneas no usen el mismo enlace. */
    Optional<Invitation> lockByToken(String tokenHash) {
        return jdbc.sql("""
                        SELECT i.id, i.user_id, i.tenant_id, t.name AS tenant_name, u.display_name, u.email,
                               i.expires_at, i.used_at IS NOT NULL AS used, i.revoked_at IS NOT NULL AS revoked
                          FROM account_invitation i
                          JOIN tenant t ON t.id = i.tenant_id
                          JOIN app_user u ON u.id = i.user_id
                         WHERE i.token_hash = ?
                         FOR UPDATE OF i""")
                .param(tokenHash)
                .query((rs, n) -> new Invitation(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class), rs.getString("tenant_name"),
                        rs.getString("display_name"), rs.getString("email"),
                        rs.getTimestamp("expires_at").toInstant(), rs.getBoolean("used"), rs.getBoolean("revoked")))
                .optional();
    }

    boolean markUsed(UUID id, Instant now) {
        return jdbc.sql("UPDATE account_invitation SET used_at = ? WHERE id = ? AND used_at IS NULL AND revoked_at IS NULL")
                .param(now.atOffset(ZoneOffset.UTC)).param(id).update() == 1;
    }
}
