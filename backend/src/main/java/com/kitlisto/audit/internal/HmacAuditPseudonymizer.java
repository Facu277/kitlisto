package com.kitlisto.audit.internal;

import com.kitlisto.audit.AuditPseudonymizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/**
 * HMAC-SHA256 con la clave {@code kitlisto.audit.hmac-key} (env KITLISTO_AUDIT_HMAC_KEY). Local y test traen un valor
 * de desarrollo en su YAML; en demo es obligatorio: si falta o es corto el arranque falla (sin mostrar el valor).
 */
@Component
class HmacAuditPseudonymizer implements AuditPseudonymizer {

    static final int MIN_KEY_LENGTH = 32;
    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    HmacAuditPseudonymizer(@Value("${kitlisto.audit.hmac-key:}") String hmacKey) {
        if (hmacKey == null || hmacKey.strip().length() < MIN_KEY_LENGTH) {
            throw new IllegalStateException("Falta KITLISTO_AUDIT_HMAC_KEY (kitlisto.audit.hmac-key): minimo "
                    + MIN_KEY_LENGTH + " caracteres. Es obligatoria en el perfil demo.");
        }
        this.key = new SecretKeySpec(hmacKey.strip().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    @Override
    public String hmac(String normalizedValue) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(normalizedValue.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC no disponible", ex);
        }
    }
}
