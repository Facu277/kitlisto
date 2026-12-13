package com.kitlisto.identity.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;

/**
 * Argon2id (salt 16, hash 32, paralelismo 1, 19 MiB, 2 iteraciones; perfil OWASP). Prefijo versionado
 * {@code {argon2id-v1}} para poder migrar parametros: upgradeEncoding re-hashea al login.
 */
@Configuration(proxyBeanMethods = false)
class PasswordEncoderConfiguration {

    static final String ID = "argon2id-v1";

    @Bean
    PasswordEncoder passwordEncoder() {
        @SuppressWarnings("deprecation")
        Argon2PasswordEncoder argon2 = new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
        return new DelegatingPasswordEncoder(ID, Map.of(ID, argon2));
    }
}
