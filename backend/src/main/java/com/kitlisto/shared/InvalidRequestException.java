package com.kitlisto.shared;

/**
 * Solicitud bien formada pero invalida por una regla de negocio (400). Codigo y mensaje son seguros para el cliente:
 * nunca incluyen valores ingresados.
 */
public class InvalidRequestException extends RuntimeException {

    private final String code;

    public InvalidRequestException(String code, String safeMessage) {
        super(safeMessage);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
