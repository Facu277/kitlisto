package com.kitlisto.identity.user;

import java.util.UUID;

/** Fila de app_user necesaria para autenticar. toString() no expone el hash ni el email. */
public record AppUser(UUID id, String email, String passwordHash, String displayName, String status) {

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }

    @Override
    public String toString() {
        return "AppUser[id=" + id + "]";
    }
}
