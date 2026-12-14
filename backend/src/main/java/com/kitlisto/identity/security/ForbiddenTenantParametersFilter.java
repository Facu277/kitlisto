package com.kitlisto.identity.security;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Set;

/**
 * El tenant sale solo de la sesion. Cualquier intento de fijarlo desde el cliente se rechaza con 400 en TODAS las
 * rutas: cabeceras (X-Tenant-Id, X-Bookstore-Id, X-Owner-Id, X-Institution-Id y variantes), parametros de query o de
 * formulario (tenantId, tenant_id, tenant-id, tenant.id, ownerId, bookstoreId, institutionId... sin distinguir
 * mayusculas). En el cuerpo JSON lo
 * cubre fail-on-unknown-properties=true (los DTO no tienen esos campos).
 */
final class ForbiddenTenantParametersFilter extends OncePerRequestFilter {

    /** Nombres normalizados (minusculas sin '.', '-', '_' ni espacios). */
    static final Set<String> FORBIDDEN_NAMES = Set.of("tenantid", "ownerid", "bookstoreid", "institutionid");
    static final Set<String> FORBIDDEN_HEADERS = Set.of("tenantid", "ownerid", "bookstoreid", "institutionid",
            "xtenantid", "xownerid", "xbookstoreid", "xinstitutionid");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (hasForbiddenHeader(request.getHeaderNames()) || hasForbiddenQueryParameter(request.getQueryString())
                || hasForbiddenName(request.getParameterNames())) {
            ProblemResponses.write(response, HttpStatus.BAD_REQUEST, ErrorCodes.TENANT_NOT_ALLOWED, "Solicitud inválida",
                    "El tenant no puede indicarse en la solicitud; se determina por la sesión.");
            return;
        }
        chain.doFilter(request, response);
    }

    static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[.\\-_\\s]", "");
    }

    static boolean hasForbiddenHeader(Enumeration<String> names) {
        if (names == null) {
            return false;
        }
        return Collections.list(names).stream().anyMatch(n -> FORBIDDEN_HEADERS.contains(normalize(n)));
    }

    static boolean hasForbiddenName(Enumeration<String> names) {
        if (names == null) {
            return false;
        }
        return Collections.list(names).stream().anyMatch(n -> FORBIDDEN_NAMES.contains(normalize(n)));
    }

    static boolean hasForbiddenQueryParameter(String query) {
        if (query == null || query.isEmpty()) {
            return false;
        }
        for (String pair : query.split("&")) {
            String rawName = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : pair;
            String name;
            try {
                name = URLDecoder.decode(rawName, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException malformed) {
                return true; // codificacion invalida: se rechaza
            }
            if (FORBIDDEN_NAMES.contains(normalize(name))) {
                return true;
            }
        }
        return false;
    }
}
