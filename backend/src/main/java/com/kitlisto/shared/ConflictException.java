package com.kitlisto.shared;

import java.util.Map;

/** Conflicto de estado (409). Codigo y mensaje son seguros para el cliente: nunca incluyen valores ingresados. */
public class ConflictException extends RuntimeException {

    private final String code;
    private final Map<String, Object> properties;

    public ConflictException(String code, String safeMessage) {
        this(code, safeMessage, Map.of());
    }

    /** {@code properties}: datos extra seguros para el cliente (por ejemplo codigos estables), nunca valores ingresados. */
    public ConflictException(String code, String safeMessage, Map<String, Object> properties) {
        super(safeMessage);
        this.code = code;
        this.properties = Map.copyOf(properties);
    }

    public String code() {
        return code;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
