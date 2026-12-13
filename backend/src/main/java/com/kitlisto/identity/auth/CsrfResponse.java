package com.kitlisto.identity.auth;

/** Nombre de cabecera y valor del token CSRF a enviar en solicitudes que modifican estado. */
public record CsrfResponse(String headerName, String token) {

    @Override
    public String toString() {
        return "CsrfResponse[headerName=" + headerName + ", token=***]";
    }
}
