package com.kitlisto.identity.admin;

import com.kitlisto.shared.BusinessTime;
import com.kitlisto.orders.CommissionQueries;
import com.kitlisto.orders.CommissionQueries.AccountCommission;
import com.kitlisto.tenancy.PlatformTransactions;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Reporte de comision simulada por libreria y mes (6c), en modo admin de plataforma: la base solo le muestra pagos con
 * comision (montos y fechas). Simulacion: KitListo no cobra ni factura comisiones en esta version.
 */
@Service
public class CommissionReportService {

    static final ZoneId ZONE = BusinessTime.ZONE;

    public record Report(YearMonth month, BigDecimal currentRate, List<AccountCommission> accounts, int payments,
                         BigDecimal collected, BigDecimal commission) {
    }

    private final PlatformTransactions transactions;
    private final CommissionQueries queries;

    CommissionReportService(PlatformTransactions transactions, CommissionQueries queries) {
        this.transactions = transactions;
        this.queries = queries;
    }

    public Report month(UUID adminId, YearMonth month) {
        List<AccountCommission> rows = transactions.readAsPlatformAdmin(adminId, () -> queries.byAccount(
                month.atDay(1).atStartOfDay(ZONE).toInstant(), month.plusMonths(1).atDay(1).atStartOfDay(ZONE).toInstant()));
        return new Report(month, queries.currentRate(), rows, rows.stream().mapToInt(AccountCommission::payments).sum(),
                rows.stream().map(AccountCommission::collected).reduce(BigDecimal.ZERO, BigDecimal::add),
                rows.stream().map(AccountCommission::commission).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}
