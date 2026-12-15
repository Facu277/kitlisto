package com.kitlisto.orders;

import com.kitlisto.shared.BusinessTime;
import com.kitlisto.offers.OfferModels.PlanUsage;
import com.kitlisto.offers.OfferService;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * Plan de la libreria activa (6c): uso del limite de ofertas y comision simulada del mes (hora de Argentina).
 * Simulacion: KitListo no cobra ni factura comisiones en esta version.
 */
@Service
@TenantTransactional
public class BookstorePlanService {

    public static final ZoneId ZONE = BusinessTime.ZONE;

    public record PlanSummary(PlanUsage usage, boolean onlinePayments, BigDecimal commissionPercent, YearMonth month,
                              CommissionQueries.Totals commission) {
    }

    private final OfferService offers;
    private final CommissionQueries commissions;
    private final CommissionPolicy policy;
    private final Clock clock;

    BookstorePlanService(OfferService offers, CommissionQueries commissions, CommissionPolicy policy, Clock clock) {
        this.offers = offers;
        this.commissions = commissions;
        this.policy = policy;
        this.clock = clock;
    }

    public PlanSummary summary() {
        PlanUsage usage = offers.planUsage();
        YearMonth month = YearMonth.now(clock.withZone(ZONE));
        var totals = commissions.forTenant(TenantContextHolder.require().tenantId(),
                month.atDay(1).atStartOfDay(ZONE).toInstant(), month.plusMonths(1).atDay(1).atStartOfDay(ZONE).toInstant());
        return new PlanSummary(usage, usage.plan().onlinePayments(), policy.rate(), month, totals);
    }
}
