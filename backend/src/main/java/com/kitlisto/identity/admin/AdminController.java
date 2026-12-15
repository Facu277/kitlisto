package com.kitlisto.identity.admin;

import com.kitlisto.shared.BusinessTime;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.audit.AuditQueries;
import com.kitlisto.identity.admin.AdminService.Kind;
import com.kitlisto.identity.admin.AdminService.Reason;
import com.kitlisto.identity.admin.AdminService.TenantDetail;
import com.kitlisto.identity.security.PlatformAdminPrincipal;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.SafeText;
import com.kitlisto.tenancy.TenantPlan;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/** Administracion de la plataforma (6a). Solo PLATFORM_ADMIN con segundo factor confirmado. */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Administración", description = "Altas, verificación, suspensión y auditoría de la plataforma")
public class AdminController {

    static final ZoneId ZONE = BusinessTime.ZONE;
    private static final String ADMIN = "hasRole('PLATFORM_ADMIN')";

    public record CreateTenantRequest(
            @NotNull Kind kind,
            @NotBlank @Size(min = 2, max = 160) @SafeText String name,
            @NotBlank @Pattern(regexp = "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$") String slug,
            @NotBlank @Size(min = 2, max = 120) @SafeText String responsibleName,
            @NotBlank @Email @Size(max = 254) @SafeText String responsibleEmail,
            boolean verified) {
        @Override
        public String toString() {
            return "CreateTenantRequest[kind=" + kind + "]";
        }
    }

    public record StatusChangeRequest(@NotNull Reason reason, @Size(max = 300) @SafeText String note) {
    }

    public record PlanChangeRequest(@NotNull TenantPlan plan, @NotNull Reason reason,
                                    @Size(max = 300) @SafeText String note) {
    }

    private final AdminService admin;
    private final CommissionReportService commissions;

    public AdminController(AdminService admin, CommissionReportService commissions) {
        this.admin = admin;
        this.commissions = commissions;
    }

    @GetMapping("/commissions")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Comisión simulada por librería en un mes (AAAA-MM, hora de Argentina); no hay cobros")
    public CommissionReportResponse commissions(@AuthenticationPrincipal PlatformAdminPrincipal me,
                                                      @RequestParam(required = false)
                                                      @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])") String month) {
        YearMonth target = month == null ? YearMonth.now(CommissionReportService.ZONE) : YearMonth.parse(month);
        CommissionReportService.Report r = commissions.month(me.userId(), target);
        return new CommissionReportResponse(r.month().toString(), r.currentRate().toPlainString(),
                r.accounts().stream().map(a -> new AccountCommissionResponse(a.accountId(), a.accountName(), a.plan(),
                        a.payments(), money(a.collected()), money(a.commission()))).toList(),
                r.payments(), money(r.collected()), money(r.commission()));
    }

    /** Montos como texto con 2 decimales (convencion de la API). Solo montos y cantidades, sin pedidos. */
    public record CommissionReportResponse(String month, @Schema(type = "string") String currentRate,
                                           List<AccountCommissionResponse> accounts, int payments,
                                           @Schema(type = "string") String collected,
                                           @Schema(type = "string") String commission) {
    }

    public record AccountCommissionResponse(UUID accountId, String accountName, String plan, int payments,
                                            @Schema(type = "string") String collected,
                                            @Schema(type = "string") String commission) {
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    @GetMapping("/tenants")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Librerías e instituciones, con filtros por tipo, estado y texto")
    public PageResult<AdminRepository.TenantRow> tenants(@AuthenticationPrincipal PlatformAdminPrincipal me,
                                                         @RequestParam(required = false) Kind kind,
                                                         @RequestParam(required = false)
                                                         @Pattern(regexp = "PENDING|VERIFIED|SUSPENDED") String status,
                                                         @RequestParam(required = false) @Size(max = 80) @SafeText String q,
                                                         @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
                                                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return admin.listTenants(me.userId(), kind, status, q, page, size);
    }

    @PostMapping(path = "/tenants", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Alta de librería o institución con su responsable; envía la invitación por email")
    public ResponseEntity<TenantDetail> create(@AuthenticationPrincipal PlatformAdminPrincipal me,
                                               @Valid @RequestBody CreateTenantRequest body) {
        return ResponseEntity.status(201).body(admin.createTenant(me.userId(), new AdminService.NewTenant(body.kind(),
                body.name().strip(), body.slug(), body.responsibleName().strip(), body.responsibleEmail(),
                body.verified())));
    }

    @GetMapping("/tenants/{id}")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Detalle de la cuenta y sus usuarios")
    public TenantDetail tenant(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id) {
        return admin.tenant(me.userId(), id);
    }

    @PostMapping(path = "/tenants/{id}/plan", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Cambia el plan simulado de una librería (BASICO o PRO); no hay cobros")
    public TenantDetail plan(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id,
                             @Valid @RequestBody PlanChangeRequest body) {
        return admin.changePlan(me.userId(), id, body.plan(), body.reason(), body.note());
    }

    @PostMapping(path = "/tenants/{id}/verify", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Verifica una cuenta pendiente")
    public TenantDetail verify(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id,
                               @Valid @RequestBody StatusChangeRequest body) {
        return admin.verify(me.userId(), id, body.reason(), body.note());
    }

    @PostMapping(path = "/tenants/{id}/suspend", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Suspende una cuenta: sus usuarios pierden el acceso y sus ofertas salen del portal")
    public TenantDetail suspend(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id,
                                @Valid @RequestBody StatusChangeRequest body) {
        return admin.suspend(me.userId(), id, body.reason(), body.note());
    }

    @PostMapping(path = "/tenants/{id}/reactivate", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Reactiva una cuenta suspendida (vuelve a verificada si lo estaba)")
    public TenantDetail reactivate(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id,
                                   @Valid @RequestBody StatusChangeRequest body) {
        return admin.reactivate(me.userId(), id, body.reason(), body.note());
    }

    @PostMapping("/tenants/{id}/invitation")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Reenvía la invitación al responsable (el enlace anterior deja de funcionar)")
    public TenantDetail resendInvitation(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id) {
        return admin.resendInvitation(me.userId(), id);
    }

    @PostMapping(path = "/users/{id}/disable", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Desactiva un usuario: su sesión se corta en el próximo pedido")
    public ResponseEntity<Void> disableUser(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id,
                                            @Valid @RequestBody StatusChangeRequest body) {
        admin.disableUser(me.userId(), id, body.reason(), body.note());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/users/{id}/enable", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(summary = "Reactiva un usuario desactivado")
    public ResponseEntity<Void> enableUser(@AuthenticationPrincipal PlatformAdminPrincipal me, @PathVariable UUID id,
                                           @Valid @RequestBody StatusChangeRequest body) {
        admin.enableUser(me.userId(), id, body.reason(), body.note());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/audit")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Bitácora de auditoría de toda la plataforma. 'account': id de la librería o institución "
            + "(los parámetros de tenant siguen prohibidos); fechas en hora de Argentina, 'hasta' inclusive")
    public PageResult<AuditQueries.Entry> audit(@AuthenticationPrincipal PlatformAdminPrincipal me,
                                                @RequestParam(name = "account", required = false) UUID account,
                                                @RequestParam(required = false) @Pattern(regexp = "[A-Z_]{1,80}") String action,
                                                @RequestParam(required = false) AuditOutcome outcome,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
                                                @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        AuditQueries.Filter filter = new AuditQueries.Filter(account, action, outcome,
                from == null ? null : from.atStartOfDay(ZONE).toInstant(),
                to == null ? null : to.plusDays(1).atStartOfDay(ZONE).toInstant());
        return admin.audit(me.userId(), filter, page, size);
    }
}
