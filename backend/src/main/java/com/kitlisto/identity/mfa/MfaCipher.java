package com.kitlisto.identity.mfa;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Cifra el secreto TOTP en reposo con AES-256-GCM. La clave sale de {@code kitlisto.identity.mfa-key} (env
 * KITLISTO_MFA_KEY, minimo 32 caracteres; se deriva con SHA-256). Local y test traen un valor de desarrollo; en demo
 * es obligatoria: si falta el arranque falla sin mostrar el valor.
 */
@Component
public class MfaCipher {

    static final int MIN_KEY_LENGTH = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    MfaCipher(@Value("${kitlisto.identity.mfa-key:}") String rawKey) {
        if (rawKey == null || rawKey.strip().length() < MIN_KEY_LENGTH) {
            throw new IllegalStateException("Falta KITLISTO_MFA_KEY (kitlisto.identity.mfa-key): minimo "
                    + MIN_KEY_LENGTH + " caracteres. Es obligatoria en el perfil demo.");
        }
        try {
            byte[] derived = MessageDigest.getInstance("SHA-256").digest(rawKey.strip().getBytes(StandardCharsets.UTF_8));
            this.key = new SecretKeySpec(derived, "AES");
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }

    public String encrypt(byte[] plain) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] sealed = cipher.doFinal(plain);
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("No se pudo cifrar el secreto", ex);
        }
    }

    public byte[] decrypt(String encoded) {
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            return cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("No se pudo descifrar el secreto");
        }
    }
}
