package com.kitlisto.identity.admin;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.audit.AuditQueries;
import com.kitlisto.identity.account.InvitationTokens;
import com.kitlisto.identity.admin.AdminRepository.MemberRow;
import com.kitlisto.identity.admin.AdminRepository.TenantRow;
import com.kitlisto.identity.auth.AuthService;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.shared.AfterCommit;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.kitlisto.tenancy.PlatformTransactions;
import com.kitlisto.tenancy.TenantPlan;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Casos de uso del admin de plataforma (6a): alta de librerias e instituciones con su cuenta responsable (invitacion por
 * enlace de un solo uso, el admin nunca conoce la contrasena), verificacion, suspension y reactivacion, alta y baja de
 * usuarios y visor de auditoria. Todo corre en modo admin de plataforma (RLS) y cada cambio queda auditado con el
 * tenant afectado.
 */
@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);
    static final Duration INVITATION_TTL = Duration.ofHours(72);
    static final String ACTIVATION_PATH = "/activar/";

    public enum Kind { BOOKSTORE, INSTITUTION }

    /** Motivo de un cambio de estado (lista cerrada). OTRO exige nota. */
    public enum Reason { DOCUMENTACION_VERIFICADA, DOCUMENTACION_PENDIENTE, INCUMPLIMIENTO, PEDIDO_DEL_TITULAR, SEGURIDAD,
        REVISION_SUPERADA, OTRO }

    public record NewTenant(Kind kind, String name, String slug, String responsibleName, String responsibleEmail,
                            boolean verified) {
        @Override
        public String toString() {
            return "NewTenant[kind=" + kind + "]";
        }
    }

    public record TenantDetail(TenantRow tenant, List<MemberRow> members) {
    }

    private final PlatformTransactions transactions;
    private final AdminRepository repository;
    private final AuditLog audit;
    private final AuditQueries auditQueries;
    private final EmailSender email;
    private final PasswordEncoder encoder;
    private final Clock clock;

    AdminService(PlatformTransactions transactions, AdminRepository repository, AuditLog audit,
                 AuditQueries auditQueries, EmailSender email, PasswordEncoder encoder, Clock clock) {
        this.transactions = transactions;
        this.repository = repository;
        this.audit = audit;
        this.auditQueries = auditQueries;
        this.email = email;
        this.encoder = encoder;
        this.clock = clock;
    }

    public PageResult<TenantRow> listTenants(UUID adminId, Kind kind, String status, String query, int page, int size) {
        return transactions.readAsPlatformAdmin(adminId, () -> repository.listTenants(
                kind == null ? null : kind.name(), status, query, page, size, clock.instant()));
    }

    public TenantDetail tenant(UUID adminId, UUID tenantId) {
        return transactions.readAsPlatformAdmin(adminId, () -> {
            TenantRow row = repository.findTenant(tenantId, clock.instant()).orElseThrow(ResourceNotFoundException::new);
            return new TenantDetail(row, repository.members(tenantId, clock.instant()));
        });
    }

    /** Crea la cuenta, su responsable sin contrasena utilizable y la invitacion; el email sale al confirmar. */
    public TenantDetail createTenant(UUID adminId, NewTenant request) {
        String responsibleEmail = AuthService.normalizeEmail(request.responsibleEmail());
        if (!EmailSender.RECIPIENT_PATTERN.matcher(responsibleEmail).matches()) {
            throw new InvalidRequestException(ErrorCodes.VALIDATION_FAILED, "El email del responsable no es válido.");
        }
        // Contrasena aleatoria descartada: nadie puede iniciar sesion hasta activar la cuenta con el enlace.
        String unusableHash = encoder.encode(InvitationTokens.newToken());
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String token = InvitationTokens.newToken();
        return transactions.asPlatformAdmin(adminId, () -> {
            Instant now = clock.instant();
            if (repository.slugExists(request.slug())) {
                throw new ConflictException(ErrorCodes.SLUG_TAKEN, "Ya existe una cuenta con ese identificador.");
            }
            if (repository.emailExists(responsibleEmail)) {
                throw new ConflictException(ErrorCodes.EMAIL_IN_USE, "Ese email ya tiene una cuenta en KitListo.");
            }
            String kind = request.kind().name();
            repository.insertUser(userId, responsibleEmail, unusableHash, request.responsibleName());
            repository.insertTenant(tenantId, request.name(), request.slug(), kind, request.verified(), now);
            repository.insertMembership(tenantId, kind, userId,
                    request.kind() == Kind.BOOKSTORE ? "BOOKSTORE_OWNER" : "INSTITUTION_ADMIN");
            repository.insertInvitation(userId, tenantId, InvitationTokens.hash(token), now.plus(INVITATION_TTL), adminId);
            record(adminId, "ADMIN_TENANT_CREATED", tenantId, "tenant", tenantId,
                    Map.of("kind", kind, "verified", request.verified()));
            sendInvitation(responsibleEmail, token);
            return new TenantDetail(repository.findTenant(tenantId, now).orElseThrow(),
                    repository.members(tenantId, now));
        });
    }

    public TenantDetail verify(UUID adminId, UUID tenantId, Reason reason, String note) {
        return changeStatus(adminId, tenantId, List.of("PENDING"), "VERIFIED", "ADMIN_TENANT_VERIFIED", reason, note);
    }

    public TenantDetail suspend(UUID adminId, UUID tenantId, Reason reason, String note) {
        return changeStatus(adminId, tenantId, List.of("PENDING", "VERIFIED"), "SUSPENDED", "ADMIN_TENANT_SUSPENDED",
                reason, note);
    }

    /** Vuelve a VERIFIED si alguna vez estuvo verificada; si no, a PENDING. */
    public TenantDetail reactivate(UUID adminId, UUID tenantId, Reason reason, String note) {
        return changeStatus(adminId, tenantId, List.of("SUSPENDED"), null, "ADMIN_TENANT_REACTIVATED", reason, note);
    }

    private TenantDetail changeStatus(UUID adminId, UUID tenantId, List<String> from, String to, String action,
                                      Reason reason, String note) {
        requireNoteForOther(reason, note);
        return transactions.asPlatformAdmin(adminId, () -> {
            Instant now = clock.instant();
            TenantRow current = repository.lockTenant(tenantId, now).orElseThrow(ResourceNotFoundException::new);
            String target = to != null ? to : (current.verifiedAt() != null ? "VERIFIED" : "PENDING");
            if (!from.contains(current.status()) || !repository.changeTenantStatus(tenantId, from, target, now)) {
                throw new ConflictException(ErrorCodes.INVALID_TENANT_TRANSITION,
                        "La cuenta no está en un estado que permita este cambio.");
            }
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("from", current.status());
            metadata.put("to", target);
            metadata.put("reason", reason.name());
            metadata.put("note", blankToNull(note));
            record(adminId, action, tenantId, "tenant", tenantId, metadata);
            return new TenantDetail(repository.findTenant(tenantId, now).orElseThrow(),
                    repository.members(tenantId, now));
        });
    }

    /**
     * Cambia el plan simulado de una libreria (6c). Al pasar a BASICO no se tocan las ofertas ya publicadas: solo deja
     * de poder publicar mas hasta bajar del limite, y el pago online se corta para pedidos nuevos. Sin cobros.
     */
    public TenantDetail changePlan(UUID adminId, UUID tenantId, TenantPlan plan, Reason reason, String note) {
        requireNoteForOther(reason, note);
        return transactions.asPlatformAdmin(adminId, () -> {
            Instant now = clock.instant();
            TenantRow current = repository.lockTenant(tenantId, now).orElseThrow(ResourceNotFoundException::new);
            if (!"BOOKSTORE".equals(current.kind()) || !repository.changeTenantPlan(tenantId, plan.name())) {
                throw new ConflictException(ErrorCodes.INVALID_TENANT_TRANSITION,
                        "El plan se cambia solo en librerías, y tiene que ser distinto del actual.");
            }
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("from", current.plan());
            metadata.put("to", plan.name());
            metadata.put("reason", reason.name());
            metadata.put("note", blankToNull(note));
            record(adminId, "ADMIN_TENANT_PLAN_CHANGED", tenantId, "tenant", tenantId, metadata);
            return new TenantDetail(repository.findTenant(tenantId, now).orElseThrow(),
                    repository.members(tenantId, now));
        });
    }

    /** Nuevo enlace para el responsable que aun no activo su cuenta; el anterior deja de funcionar. */
    public TenantDetail resendInvitation(UUID adminId, UUID tenantId) {
        String token = InvitationTokens.newToken();
        return transactions.asPlatformAdmin(adminId, () -> {
            Instant now = clock.instant();
            TenantRow tenant = repository.lockTenant(tenantId, now).orElseThrow(ResourceNotFoundException::new);
            if (tenant.responsibleId() == null || "ACCEPTED".equals(tenant.invitation())
                    || "NONE".equals(tenant.invitation())) {
                throw new ConflictException(ErrorCodes.INVITATION_NOT_PENDING,
                        "La cuenta responsable ya está activa: no hay invitación para reenviar.");
            }
            repository.revokePendingInvitations(tenant.responsibleId(), now);
            repository.insertInvitation(tenant.responsibleId(), tenantId, InvitationTokens.hash(token),
                    now.plus(INVITATION_TTL), adminId);
            record(adminId, "ADMIN_INVITATION_RESENT", tenantId, "app_user", tenant.responsibleId(), Map.of());
            sendInvitation(tenant.responsibleEmail(), token);
            return new TenantDetail(repository.findTenant(tenantId, now).orElseThrow(),
                    repository.members(tenantId, now));
        });
    }

    public void disableUser(UUID adminId, UUID userId, Reason reason, String note) {
        changeUser(adminId, userId, "ACTIVE", "DISABLED", "ADMIN_USER_DISABLED", reason, note);
    }

    public void enableUser(UUID adminId, UUID userId, Reason reason, String note) {
        changeUser(adminId, userId, "DISABLED", "ACTIVE", "ADMIN_USER_ENABLED", reason, note);
    }

    private void changeUser(UUID adminId, UUID userId, String from, String to, String action, Reason reason,
                            String note) {
        requireNoteForOther(reason, note);
        transactions.asPlatformAdmin(adminId, () -> {
            AdminRepository.ManagedUser user = repository.findUser(userId).orElseThrow(ResourceNotFoundException::new);
            if (user.platformAdmin() || user.id().equals(adminId)) {
                throw new ConflictException(ErrorCodes.USER_NOT_MANAGEABLE,
                        "Las cuentas de administración de la plataforma no se gestionan desde acá.");
            }
            if (!from.equals(user.status()) || !repository.setUserStatus(userId, from, to)) {
                throw new ConflictException(ErrorCodes.USER_NOT_MANAGEABLE, "El usuario ya está en ese estado.");
            }
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("reason", reason.name());
            metadata.put("note", blankToNull(note));
            record(adminId, action, repository.tenantOfUser(userId).orElse(null), "app_user", userId, metadata);
            return null;
        });
    }

    public PageResult<AuditQueries.Entry> audit(UUID adminId, AuditQueries.Filter filter, int page, int size) {
        return transactions.readAsPlatformAdmin(adminId, () -> auditQueries.search(filter, page, size));
    }

    private void record(UUID adminId, String action, UUID tenantId, String entityType, UUID entityId,
                        Map<String, Object> metadata) {
        audit.record(AuditEvent.of(action, AuditOutcome.SUCCESS, ActorType.USER, tenantId, adminId, entityType,
                entityId, metadata));
    }

    private void sendInvitation(String recipient, String token) {
        AfterCommit.run(() -> {
            try {
                email.send(new EmailSender.Notification(recipient, EmailSender.Template.ACCOUNT_INVITATION,
                        ACTIVATION_PATH + token));
            } catch (RuntimeException ex) {
                log.error("No se pudo enviar la invitacion ({})", ex.getClass().getSimpleName());
            }
        });
    }

    private static void requireNoteForOther(Reason reason, String note) {
        if (reason == Reason.OTRO && (note == null || note.isBlank())) {
            throw new InvalidRequestException(ErrorCodes.VALIDATION_FAILED, "Con el motivo OTRO la nota es obligatoria.");
        }
    }

    private static String blankToNull(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }
}
