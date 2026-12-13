package com.kitlisto.identity.auth;

/** Credenciales incorrectas, usuario inexistente/inactivo o sin membresia: siempre el mismo 401. */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Credenciales inválidas", null, false, false);
    }
}
