package com.kitlisto;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Punto de entrada del monolito modular KitListo.
 * Cada subpaquete directo de {@code com.kitlisto} es un módulo verificado por Spring Modulith.
 */
@SpringBootApplication
@OpenAPIDefinition(info = @Info(title = "KitListo API", version = "v1", description = """
        API del marketplace de kits escolares. Errores en formato Problem Details (RFC 9457) con `code`.
        Sesión por cookie HttpOnly (KL_SESSION; __Host-KL_SESSION en demo) y CSRF: toda escritura lleva la
        cabecera X-XSRF-TOKEN obtenida de GET /api/v1/auth/csrf. El tenant sale siempre de la sesión, nunca del
        cliente. Pedidos y consultas de compradores invitados usan el enlace privado (cabeceras X-Order-Token o
        X-Conversation-Token). Pagos, emails y WhatsApp son simulados en local, test y demo."""))
@SecurityScheme(name = "session", type = SecuritySchemeType.APIKEY, in = SecuritySchemeIn.COOKIE,
        paramName = "KL_SESSION", description = "Cookie de sesión (HttpOnly). Las escrituras exigen además CSRF.")
public class KitListoApplication {

    public static void main(String[] args) {
        SpringApplication.run(KitListoApplication.class, args);
    }
}
