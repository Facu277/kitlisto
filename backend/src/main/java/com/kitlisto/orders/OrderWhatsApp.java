package com.kitlisto.orders;

import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.providers.WhatsAppLinkGenerator;
import org.springframework.stereotype.Component;

/**
 * Enlace de WhatsApp de la libreria hacia el comprador, con texto sugerido (codigo del pedido y libreria; sin datos
 * personales en el texto). Nunca envia nada: la persona decide abrirlo. Si el telefono no se puede interpretar con
 * seguridad, no hay enlace.
 */
@Component
public class OrderWhatsApp {

    private final WhatsAppLinkGenerator generator;

    OrderWhatsApp(WhatsAppLinkGenerator generator) {
        this.generator = generator;
    }

    /** URL wa.me o null (sin telefono, anonimizado o numero no interpretable). */
    public String url(Order order) {
        String digits = internationalDigits(order.buyer().phone());
        if (digits == null) {
            return null;
        }
        return generator.generate(digits, "Hola, te escribimos de " + order.sellerName() + " por tu pedido "
                + order.code() + " en KitListo.").url();
    }

    /**
     * Numero en formato internacional solo con digitos, de forma conservadora: con + se toma tal cual (8 a 15 digitos);
     * sin +, un numero argentino de 10 digitos (area + numero) o con 0 inicial se lleva a 549 + numero. Otro caso: null.
     */
    static String internationalDigits(String phone) {
        if (phone == null) {
            return null;
        }
        String digits = phone.replaceAll("\\D", "");
        if (phone.strip().startsWith("+")) {
            return digits.length() >= 8 && digits.length() <= 15 ? digits : null;
        }
        if (digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        return digits.length() == 10 && !digits.startsWith("0") ? "549" + digits : null;
    }
}
