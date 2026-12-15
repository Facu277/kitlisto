package com.kitlisto.orders;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Comision simulada (6c) sobre pagos online aprobados: {@code kitlisto.plans.commission-percent} (por defecto 3).
 * Es solo un calculo para el reporte: KitListo no cobra ni factura comisiones en esta version.
 */
@Component
class CommissionPolicy {

    private final BigDecimal rate;

    CommissionPolicy(@Value("${kitlisto.plans.commission-percent:3}") BigDecimal rate) {
        if (rate == null || rate.signum() < 0 || rate.compareTo(BigDecimal.valueOf(100)) > 0 || rate.scale() > 2) {
            throw new IllegalStateException("kitlisto.plans.commission-percent debe estar entre 0 y 100 (hasta 2 decimales)");
        }
        this.rate = rate.setScale(2, RoundingMode.UNNECESSARY);
    }

    BigDecimal rate() {
        return rate;
    }
}
