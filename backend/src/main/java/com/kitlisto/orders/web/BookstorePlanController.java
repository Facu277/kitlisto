package com.kitlisto.orders.web;

import com.kitlisto.orders.BookstorePlanService;
import com.kitlisto.orders.BookstorePlanService.PlanSummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Plan simulado de la librería (6c). Solo el propietario. */
@RestController
@Tag(name = "Plan (librería)", description = "Plan simulado, uso del límite y comisión simulada del mes")
public class BookstorePlanController {

    private final BookstorePlanService plans;

    public BookstorePlanController(BookstorePlanService plans) {
        this.plans = plans;
    }

    /** Montos como texto con 2 decimales (convencion de la API). {@code limit} null = sin limite. */
    public record PlanResponse(Usage usage, boolean onlinePayments, @Schema(type = "string") String commissionPercent,
                               String month, Totals commission) {
    }

    public record Usage(String plan, int visibleOffers, Integer limit) {
    }

    public record Totals(int payments, @Schema(type = "string") String collected,
                         @Schema(type = "string") String commission) {
    }

    @GetMapping("/api/v1/bookstore/plan")
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Plan, ofertas publicadas sobre el límite y comisión simulada del mes (no hay cobros)")
    public PlanResponse plan() {
        PlanSummary s = plans.summary();
        return new PlanResponse(new Usage(s.usage().plan().name(), s.usage().visibleOffers(), s.usage().limit()),
                s.onlinePayments(), s.commissionPercent().toPlainString(), s.month().toString(),
                new Totals(s.commission().payments(), money(s.commission().collected()),
                        money(s.commission().commission())));
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
