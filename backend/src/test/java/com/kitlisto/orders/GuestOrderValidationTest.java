package com.kitlisto.orders;

import com.kitlisto.orders.OrderModels.NewOrder;
import com.kitlisto.shared.InvalidRequestException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Datos minimos del adulto: nombre y al menos un contacto valido (solo datos sinteticos). */
class GuestOrderValidationTest {

    private static NewOrder order(String name, String email, String phone, int quantity) {
        return new NewOrder(UUID.randomUUID(), UUID.randomUUID(), quantity, name, email, phone, UUID.randomUUID());
    }

    @Test
    void normalizesBlanksAndSpaces() {
        NewOrder n = GuestOrderService.normalize(order("  Adulto   Ficticio ", " a@example.test ", "  ", 1));
        assertThat(n.buyerName()).isEqualTo("Adulto Ficticio");
        assertThat(n.buyerEmail()).isEqualTo("a@example.test");
        assertThat(n.buyerPhone()).isNull();
        assertThat(GuestOrderService.normalize(order("Adulto", null, "+54 (388) 400-0000", 3)).buyerPhone())
                .isEqualTo("+54 (388) 400-0000");
    }

    @Test
    void requiresANameAndOneValidContact() {
        for (NewOrder bad : new NewOrder[]{order("A", "a@example.test", null, 1), order("Adulto", null, null, 1),
                order("Adulto", "", " ", 1), order("Adulto", "sin-arroba", null, 1), order("Adulto", null, "1234567", 1),
                order("Adulto", null, "38840000x0", 1), order("Adulto", "a@example.test", null, 0),
                order("Adulto", "a@example.test", null, 4)}) {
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
}
