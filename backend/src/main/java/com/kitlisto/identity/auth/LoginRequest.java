package com.kitlisto.identity.auth;

import com.kitlisto.shared.SafeText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Credenciales. {@code totpCode}: codigo de 6 digitos de la app autenticadora, solo para admins de plataforma con
 * segundo factor activo. toString() nunca expone la contrasena, el codigo ni el email.
 */
public record LoginRequest(
        @NotBlank @Size(max = 254) @SafeText String email,
        @NotBlank @Size(max = 128) @Schema(format = "password") String password,
        @Pattern(regexp = "\\d{6}") String totpCode) {

    public LoginRequest(String email, String password) {
        this(email, password, null);
    }

    @Override
    public String toString() {
        return "LoginRequest[email=***, password=***, totpCode=***]";
    }
}
