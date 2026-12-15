package com.kitlisto.identity.security;

/** Nombres de atributos compartidos entre el guard de sesion y el controlador de auth. */
public final class SessionAttributes {

    /** Atributo de sesion (epoch millis) fijado al login; base de la vida absoluta de 12 h. */
    public static final String CREATED_AT = "kl.createdAt";
    /** Atributo de solicitud con la membresia ya revalidada. */
    public static final String ACTIVE_MEMBERSHIP = "kl.activeMembership";

    /** Intentos fallidos de confirmar el segundo factor en esta sesion. */
    public static final String MFA_ATTEMPTS = "kl.mfaAttempts";

    private SessionAttributes() {
    }
}
