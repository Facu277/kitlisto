package com.kitlisto.shared;

/**
 * El recurso no existe o no es visible para el tenant actual. Se traduce siempre al mismo 404
 * para no revelar si el identificador pertenece a otro tenant.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException() {
        super("Recurso no encontrado");
    }
}
