package com.kitlisto.shared;

/** Conflicto de estado (409). Codigo y mensaje son seguros para el cliente: nunca incluyen valores ingresados. */
public class ConflictException extends RuntimeException {

    private final String code;

    public ConflictException(String code, String safeMessage) {
        super(safeMessage);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
