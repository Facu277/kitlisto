package com.kitlisto.identity.auth;

/** Demasiados hashes Argon2id simultaneos (503). */
public class AuthBusyException extends RuntimeException {

    public AuthBusyException() {
        super("Servicio ocupado", null, false, false);
    }
}
