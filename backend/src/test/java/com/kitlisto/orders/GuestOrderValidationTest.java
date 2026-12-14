package com.kitlisto.orders;

import com.kitlisto.offers.OfferModels.Deposit;
import com.kitlisto.offers.OfferModels.DepositType;
import com.kitlisto.orders.OrderModels.NewOrder;
import com.kitlisto.shared.InvalidRequestException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Datos minimos del adulto: nombre y al menos un contacto valido (solo datos sinteticos). */
class GuestOrderValidationTest {

    private static NewOrder order(String name, String email, String phone, int quantity) {
        return new NewOrder(UUID.randomUUID(), UUID.randomUUID(), quantity, null, name, email, phone, UUID.randomUUID());
    }

    @Test
    void normalizesBlanksAndSpaces() {
        NewOrder n = GuestOrderService.normalize(order("  Adulto   Ficticio ", " a@example.test ", "  ", 1));
        assertThat(n.buyerName()).isEqualTo("Adulto Ficticio");
        assertThat(n.buyerEmail()).isEqualTo("a@example.test");
        assertThat(n.buyerPhone()).isNull();
        assertThat(n.paymentMethod()).isEqualTo("PAY_AT_STORE");
        assertThat(GuestOrderService.normalize(order("Adulto", null, "+54 (388) 400-0000", 3)).buyerPhone())
                .isEqualTo("+54 (388) 400-0000");
    }

    @Test
    void requiresANameAndOneValidContact() {
        for (NewOrder bad : new NewOrder[]{order("A", "a@example.test", null, 1), order("Adulto", null, null, 1),
                order("Adulto", "", " ", 1), order("Adulto", "sin-arroba", null, 1), order("Adulto", null, "1234567", 1),
                order("Adulto", null, "38840000x0", 1), order("Adulto", "a@example.test", null, 0),
                order("Adulto", "a@example.test", null, 4),
                new NewOrder(UUID.randomUUID(), UUID.randomUUID(), 1, "TARJETA", "Adulto", "a@example.test", null,
                        UUID.randomUUID())}) {
            assertThatThrownBy(() -> GuestOrderService.normalize(bad)).isInstanceOf(InvalidRequestException.class)
                    .satisfies(e -> assertThat(((InvalidRequestException) e).code()).isEqualTo("ORDER_INVALID"));
        }
    }

    @Test
    void tokensAreRandomUrlSafeAndOnlyTheirHashIsComparable() {
        String a = OrderTokens.newToken();
        String b = OrderTokens.newToken();
        assertThat(a).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(b);
        assertThat(OrderTokens.wellFormed(a)).isTrue();
        assertThat(OrderTokens.wellFormed(a + "=")).isFalse();
        assertThat(OrderTokens.wellFormed(null)).isFalse();
        assertThat(OrderTokens.hash(a)).matches("[0-9a-f]{64}").isNotEqualTo(OrderTokens.hash(b));
        assertThat(OrderTokens.newCode()).matches("KL-[0-9A-F]{8}");
    }

    @Test
    void payNowIsComputedByTheServer() {
        BigDecimal total = new BigDecimal("19000.00"); // 2 kits de 9500
        assertThat(GuestOrderService.payNow("PAY_AT_STORE", null, total, 2)).isEqualByComparingTo("0");
        assertThat(GuestOrderService.payNow("ONLINE", null, total, 2)).isEqualByComparingTo("19000.00");
        // Porcentual: sobre el total, redondeado a centavos.
        assertThat(GuestOrderService.payNow("DEPOSIT", new Deposit(DepositType.PERCENT, new BigDecimal("33")),
                new BigDecimal("100.01"), 1)).isEqualByComparingTo("33.00");
        assertThat(GuestOrderService.payNow("DEPOSIT", new Deposit(DepositType.PERCENT, new BigDecimal("20")), total, 2))
                .isEqualByComparingTo("3800.00");
        // Fija: por kit, con el total como tope.
        assertThat(GuestOrderService.payNow("DEPOSIT", new Deposit(DepositType.FIXED, new BigDecimal("2000")), total, 2))
                .isEqualByComparingTo("4000.00");
        assertThat(GuestOrderService.payNow("DEPOSIT", new Deposit(DepositType.FIXED, new BigDecimal("12000")), total, 2))
                .isEqualByComparingTo("19000.00");
    }
}
