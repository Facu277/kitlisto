package com.kitlisto.identity.user;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/** app_user no tiene RLS (el login busca por email antes de conocer tenant). La app no tiene DELETE. */
@Repository
public class UserRepository {

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AppUser> findByEmail(String normalizedEmail) {
        return jdbc.sql("SELECT id, email, password_hash, display_name, status FROM app_user WHERE lower(email) = ?")
                .param(normalizedEmail)
                .query((rs, n) -> new AppUser(rs.getObject("id", UUID.class), rs.getString("email"),
                        rs.getString("password_hash"), rs.getString("display_name"), rs.getString("status")))
                .optional();
    }

    public Optional<AppUser> findById(UUID id) {
        return jdbc.sql("SELECT id, email, password_hash, display_name, status FROM app_user WHERE id = ?")
                .param(id)
                .query((rs, n) -> new AppUser(rs.getObject("id", UUID.class), rs.getString("email"),
                        rs.getString("password_hash"), rs.getString("display_name"), rs.getString("status")))
                .optional();
    }

    public boolean isActive(UUID id) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE id = ? AND status = 'ACTIVE'").param(id)
                .query(Long.class).single() > 0;
    }

    public void updatePasswordHash(UUID id, String newHash) {
        jdbc.sql("UPDATE app_user SET password_hash = ? WHERE id = ?").param(newHash).param(id).update();
    }
}
