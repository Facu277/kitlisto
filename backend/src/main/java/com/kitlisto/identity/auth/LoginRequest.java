package com.kitlisto.identity.auth;

import com.kitlisto.shared.SafeText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Credenciales. toString() nunca expone la contrasena ni el email. */
public record LoginRequest(
        @NotBlank @Size(max = 254) @SafeText String email,
        @NotBlank @Size(max = 128) @Schema(format = "password") String password) {

    @Override
    public String toString() {
        return "LoginRequest[email=***, password=***]";
    }
}
