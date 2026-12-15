package com.kitlisto.identity.mfa;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.identity.user.AppUser;
import com.kitlisto.identity.user.UserRepository;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ResourceNotFoundException;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Segundo factor TOTP de los admins de plataforma: alta (secreto nuevo pendiente), confirmacion con un codigo y
 * verificacion en el login con proteccion contra repeticion (cada paso de 30 s se acepta una sola vez).
 */
@Service
public class MfaService {

    static final String ISSUER = "KitListo";

    /** Secreto en base32 para ingresarlo a mano en la app y URI otpauth equivalente. Solo se muestran una vez. */
    public record Setup(String secret, String otpauthUri) {
        @Override
        public String toString() {
            return "Setup[***]";
        }
    }

    private final UserRepository users;
    private final MfaCipher cipher;
    private final Clock clock;
    private final AuditLog audit;

    MfaService(UserRepository users, MfaCipher cipher, Clock clock, AuditLog audit) {
        this.users = users;
        this.cipher = cipher;
        this.clock = clock;
        this.audit = audit;
    }

    /** Genera (o regenera) el secreto pendiente. 409 si el segundo factor ya esta activo. */
    public Setup setup(UUID userId) {
        AppUser user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException());
        byte[] secret = Totp.newSecret();
        if (user.mfaEnabled() || !users.storePendingMfaSecret(userId, cipher.encrypt(secret))) {
            throw new ConflictException(ErrorCodes.MFA_ALREADY_ENABLED, "El segundo factor ya está configurado.");
        }
        String encoded = Totp.base32(secret);
        String label = URLEncoder.encode(ISSUER + ":" + user.email(), StandardCharsets.UTF_8).replace("+", "%20");
        String uri = "otpauth://totp/" + label + "?secret=" + encoded + "&issuer=" + ISSUER + "&digits=6&period=30";
        return new Setup(encoded, uri);
    }

    /** Confirma el secreto pendiente con un codigo valido. false si el codigo no coincide. */
    public boolean confirm(UUID userId, String code) {
        AppUser user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException());
        if (user.mfaEnabled()) {
            throw new ConflictException(ErrorCodes.MFA_ALREADY_ENABLED, "El segundo factor ya está configurado.");
        }
        if (user.mfaSecretEnc() == null) {
            return false;
        }
        OptionalLong step = Totp.match(cipher.decrypt(user.mfaSecretEnc()), code, clock.instant().getEpochSecond());
        if (step.isEmpty() || !users.enableMfa(userId, step.getAsLong())) {
            return false;
        }
        audit.record(AuditEvent.of("AUTH_MFA_ENABLED", AuditOutcome.SUCCESS, ActorType.USER, null, userId,
                "app_user", userId, Map.of()));
        return true;
    }

    /** Login: codigo correcto para el secreto activo y paso aun no usado. */
    public boolean verifyLogin(AppUser user, String code) {
        if (!user.mfaEnabled() || user.mfaSecretEnc() == null) {
            return false;
        }
        OptionalLong step = Totp.match(cipher.decrypt(user.mfaSecretEnc()), code, clock.instant().getEpochSecond());
        return step.isPresent() && users.consumeMfaStep(user.id(), step.getAsLong());
    }
}
