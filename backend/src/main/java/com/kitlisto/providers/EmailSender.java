package com.kitlisto.providers;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Puerto de email. Por diseño el email solo avisa que hay actividad: {@link Notification} no tiene
 * campo para el cuerpo de mensajes del usuario, y el texto sale exclusivamente de {@link Template}.
 */
public interface EmailSender {

    void send(Notification notification);

    /** Largo máximo de una dirección de correo (RFC 5321). */
    int MAX_RECIPIENT_LENGTH = 254;

    /** Dirección ASCII estricta: sin espacios, comillas, saltos de línea ni caracteres de control. */
    Pattern RECIPIENT_PATTERN = Pattern.compile(
            "[A-Za-z0-9_%+-]{1,64}(?:\\.[A-Za-z0-9_%+-]{1,64})*@"
                    + "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+");

    /**
     * Ruta interna: empieza con {@code /} y solo admite letras, dígitos, {@code /}, {@code _} y {@code -}
     * (hasta 200 caracteres). Sin {@code ?}, {@code #}, {@code \}, {@code :} ni control: no puede colarse texto libre.
     */
    Pattern ACTION_URL_PATTERN = Pattern.compile("/[A-Za-z0-9/_-]{0,199}");

    enum Template {
        NEW_MESSAGE_ACTIVITY("Tenés actividad nueva en KitListo",
                "Hay un mensaje nuevo en una de tus conversaciones. Ingresá a KitListo para leerlo."),
        ORDER_CREATED("Recibimos tu pedido en KitListo",
                "La librería tiene 48 horas para confirmarlo. Con este enlace podés ver el estado o cancelarlo."),
        ORDER_STATUS_CHANGED("Tu pedido en KitListo cambió de estado",
                "El estado de uno de tus pedidos cambió. Ingresá a KitListo para ver el detalle."),
        ORDER_LINK_RESENT("Tu enlace para ver el pedido en KitListo",
                "Pediste un enlace nuevo para ver tu pedido. El enlace anterior ya no funciona."),
        INQUIRY_CREATED("Recibimos tu consulta en KitListo",
                "La librería te va a responder por KitListo. Con este enlace podés ver la conversación."),
        INQUIRY_LINK_RESENT("Tu enlace para ver la consulta en KitListo",
                "Pediste un enlace nuevo para ver tu consulta. El enlace anterior ya no funciona."),
        ACCOUNT_INVITATION("Te invitaron a administrar una cuenta en KitListo",
                "Con este enlace definís tu contraseña y activás la cuenta. Vence en 72 horas y se puede usar una sola vez.");

        private final String subject;
        private final String text;

        Template(String subject, String text) {
            this.subject = subject;
            this.text = text;
        }

        public String subject() {
            return subject;
        }

        public String text() {
            return text;
        }
    }

    /**
     * @param recipient dirección de destino
     * @param template  plantilla fija; no admite texto libre
     * @param actionUrl ruta interna que cumple {@link #ACTION_URL_PATTERN} (p. ej. {@code /conversaciones/123})
     */
    record Notification(String recipient, Template template, String actionUrl) {
        public Notification {
            Objects.requireNonNull(template, "template");
            if (recipient == null || recipient.length() > MAX_RECIPIENT_LENGTH
                    || !RECIPIENT_PATTERN.matcher(recipient).matches()) {
                throw new IllegalArgumentException("Destinatario inválido");
            }
            if (actionUrl == null || actionUrl.startsWith("//") || !ACTION_URL_PATTERN.matcher(actionUrl).matches()) {
                throw new IllegalArgumentException("actionUrl debe ser una ruta interna simple (letras, dígitos, / _ -)");
            }
        }
    }
}
