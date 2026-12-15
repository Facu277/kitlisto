package com.kitlisto.identity.auth;

/** Contrasena correcta de un admin con segundo factor activo pero sin codigo: el cliente debe pedirlo (401). */
public class MfaRequiredException extends RuntimeException {

    public MfaRequiredException() {
        super("Se requiere el codigo de verificacion");
    }
}
