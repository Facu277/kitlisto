package com.kitlisto.identity.user;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/**
 * app_user no tiene RLS (el login busca por email antes de conocer tenant). La app no tiene DELETE; status solo lo
 * cambia un admin de plataforma (trigger) y platform_role no es modificable.
 */
@Repository
public class UserRepository {

    private static final String COLUMNS = "id, email, password_hash, display_name, status, platform_role, "
            + "mfa_secret_enc, mfa_enabled_at IS NOT NULL AS mfa_enabled, mfa_last_step";
    private static final RowMapper<AppUser> MAPPER = (rs, n) -> new AppUser(rs.getObject("id", UUID.class),
            rs.getString("email"), rs.getString("password_hash"), rs.getString("display_name"), rs.getString("status"),
            rs.getString("platform_role"), rs.getString("mfa_secret_enc"), rs.getBoolean("mfa_enabled"),
            rs.getObject("mfa_last_step", Long.class));

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AppUser> findByEmail(String normalizedEmail) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user WHERE lower(email) = ?")
                .param(normalizedEmail).query(MAPPER).optional();
    }

    public Optional<AppUser> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user WHERE id = ?").param(id).query(MAPPER).optional();
    }

    public boolean isActive(UUID id) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE id = ? AND status = 'ACTIVE'").param(id)
                .query(Long.class).single() > 0;
    }

    /** Revalidacion de la sesion de admin: activo, PLATFORM_ADMIN y (si se exige) con segundo factor confirmado. */
    public boolean isActivePlatformAdmin(UUID id, boolean requireMfa) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE id = ? AND status = 'ACTIVE' AND platform_role = ? "
                        + "AND (? = false OR mfa_enabled_at IS NOT NULL)")
                .param(id).param(AppUser.PLATFORM_ADMIN).param(requireMfa).query(Long.class).single() > 0;
    }

    public void updatePasswordHash(UUID id, String newHash) {
        jdbc.sql("UPDATE app_user SET password_hash = ? WHERE id = ?").param(newHash).param(id).update();
    }

    /** Nuevo secreto pendiente de confirmar (solo si el segundo factor aun no esta activo). */
    public boolean storePendingMfaSecret(UUID id, String secretEnc) {
        return jdbc.sql("UPDATE app_user SET mfa_secret_enc = ?, mfa_last_step = NULL "
                        + "WHERE id = ? AND mfa_enabled_at IS NULL")
                .param(secretEnc).param(id).update() == 1;
    }

    public boolean enableMfa(UUID id, long step) {
        return jdbc.sql("UPDATE app_user SET mfa_enabled_at = now(), mfa_last_step = ? "
                        + "WHERE id = ? AND mfa_enabled_at IS NULL AND mfa_secret_enc IS NOT NULL")
                .param(step).param(id).update() == 1;
    }

    /** Registra el paso TOTP usado; falla (false) si ya se uso ese paso o uno posterior (anti-repeticion). */
    public boolean consumeMfaStep(UUID id, long step) {
        return jdbc.sql("UPDATE app_user SET mfa_last_step = ? "
                        + "WHERE id = ? AND (mfa_last_step IS NULL OR mfa_last_step < ?)")
                .param(step).param(id).param(step).update() == 1;
    }
}
