package com.kitlisto.orders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reporte de comision simulada (6c): pagos online aprobados (los reembolsados no cuentan), por fecha de aprobacion.
 * Se une a la transaccion de quien llama: en modo admin de plataforma ve todas las librerias; fijada a un tenant, solo
 * ese. Solo montos y cantidades: nunca pedidos ni datos del comprador.
 */
public interface CommissionQueries {

    record AccountCommission(UUID accountId, String accountName, String plan, int payments, BigDecimal collected,
                             BigDecimal commission) {
    }

    record Totals(int payments, BigDecimal collected, BigDecimal commission) {
    }

    /** {@code from} inclusivo, {@code to} exclusivo. */
    List<AccountCommission> byAccount(Instant from, Instant to);

    Totals forTenant(UUID tenantId, Instant from, Instant to);

    /** Tasa vigente (porcentaje) que se fija en los pagos que se aprueben desde ahora. */
    BigDecimal currentRate();
}
