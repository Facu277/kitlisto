package com.kitlisto.providers.safety;

import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.FileStorage;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.SimulatedMailbox;
import com.kitlisto.providers.SubscriptionProvider;
import com.kitlisto.providers.WhatsAppLinkGenerator;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Reglas que impiden usar servicios externos reales en el MVP (perfiles local, test y demo).
 * Los mensajes de violación nombran la propiedad pero nunca su valor, para no filtrar secretos a logs.
 */
public final class ProviderSafetyCheck {

    public static final Set<String> ALLOWED_PROFILES = Set.of("local", "test", "demo");

    public static final List<Class<?>> PROVIDER_PORTS = List.of(
            PaymentProvider.class, EmailSender.class, WhatsAppLinkGenerator.class,
            FileStorage.class, SubscriptionProvider.class, SimulatedMailbox.class);

    /** Paquete que contiene las únicas implementaciones de puertos admitidas. */
    public static final String FAKE_PACKAGE = "com.kitlisto.providers.fake";

    /** Hosts de base de datos admitidos en local/test/demo (la base corre en la máquina o en el compose). */
    public static final Set<String> ALLOWED_DB_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "postgres");

    // Las claves se comparan normalizadas (ver normalize): el binder de Spring acepta variantes relajadas
    // como spring.ma-il.host, spring.mail[host] o SPRING_MAIL_HOST para la misma propiedad.
    static final String MODE_KEY = "KITLISTOPROVIDERSMODE";
    static final String PROVIDERS_PREFIX = "KITLISTOPROVIDERS";
    static final String LOGGING_CONFIG_KEY = "LOGGINGCONFIG";
    static final Set<String> DATABASE_URL_KEYS = Set.of(
            "SPRINGDATASOURCEURL", "SPRINGFLYWAYURL", "SPRINGDATASOURCEHIKARIJDBCURL");

    static final int MAX_NAME_LENGTH = 100;
    static final int MAX_VIOLATION_LENGTH = 300;

    private static final Pattern JDBC_POSTGRES_URL = Pattern.compile(
            "^jdbc:postgresql://([^/?#]*)(/[^?#]*)?(\\?[^#]*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOST_PORT_SUFFIX = Pattern.compile(":\\d{1,5}");
    private static final Set<String> DB_URL_HOST_OVERRIDE_PARAMS = Set.of("pghost", "host");
    private static final Pattern CONTROL_OR_FORMAT_CHARS = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

    /**
     * Prefijos (en forma normalizada MAYÚSCULAS_CON_GUIONES_BAJOS) de configuración de proveedores externos.
     * Su presencia con valor no vacío indica intento de conectar un servicio real.
     */
    static final List<String> FORBIDDEN_PREFIXES = List.of(
            // Email
            "SPRING_MAIL_", "SMTP_", "SENDGRID_", "MAILGUN_", "POSTMARK_", "RESEND_",
            // Pagos
            "MERCADOPAGO_", "MERCADO_PAGO_", "MP_ACCESS_TOKEN", "MP_PUBLIC_KEY", "STRIPE_", "PAYPAL_",
            "MOBBEX_", "PAYWAY_", "DECIDIR_",
            // Mensajería
            "TWILIO_", "WHATSAPP_", "META_WHATSAPP_",
            // Almacenamiento en la nube
            "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN",
            "GOOGLE_APPLICATION_CREDENTIALS", "AZURE_STORAGE_", "S3_", "GCS_");

    private static final List<String> NORMALIZED_FORBIDDEN_PREFIXES =
            FORBIDDEN_PREFIXES.stream().map(ProviderSafetyCheck::normalize).distinct().toList();

    private ProviderSafetyCheck() {
    }

    public static List<String> environmentViolations(ConfigurableEnvironment environment) {
        List<String> violations = new ArrayList<>();

        String[] active = environment.getActiveProfiles();
        String[] effective = active.length > 0 ? active : environment.getDefaultProfiles();
        for (String profile : effective) {
            if (!ALLOWED_PROFILES.contains(profile)) {
                violations.add("Perfil no permitido en el MVP: '" + sanitize(profile, MAX_NAME_LENGTH)
                        + "' (solo " + new TreeSet<>(ALLOWED_PROFILES) + ")");
            }
        }

        for (String name : propertyNames(environment)) {
            String normalized = normalize(name);
            String value = safeGet(environment, name);
            if (value == null || value.isBlank()) {
                continue;
            }
            String shown = sanitize(name, MAX_NAME_LENGTH);
            if (normalized.equals(MODE_KEY)) {
                if (!"fake".equalsIgnoreCase(value.trim())) {
                    violations.add("La propiedad '" + shown + "' debe valer 'fake'");
                }
            } else if (normalized.startsWith(PROVIDERS_PREFIX)) {
                violations.add("Configuración de proveedor externo no permitida: '" + shown + "'");
            } else if (NORMALIZED_FORBIDDEN_PREFIXES.stream().anyMatch(normalized::startsWith)) {
                violations.add("Configuración/credencial de servicio externo detectada: '" + shown + "'");
            } else if (DATABASE_URL_KEYS.contains(normalized)) {
                if (!isAllowedJdbcUrl(value)) {
                    violations.add("La propiedad '" + shown + "' debe apuntar a PostgreSQL en "
                            + new TreeSet<>(ALLOWED_DB_HOSTS) + " (sin PGHOST ni otros hosts)");
                }
            } else if (normalized.equals(LOGGING_CONFIG_KEY)) {
                if (!value.trim().regionMatches(true, 0, "classpath:", 0, "classpath:".length())) {
                    violations.add("La propiedad '" + shown + "' solo admite ubicaciones 'classpath:'");
                }
            }
        }
        return violations;
    }

    /**
     * Un bean de puerto es admisible solo si implementa {@link FakeProvider} y su clase real (detrás de proxies)
     * vive en {@value #FAKE_PACKAGE}: una clase propia que declare {@code implements FakeProvider} no basta.
     */
    public static List<String> beanViolations(Map<String, ?> providerBeans) {
        List<String> violations = new ArrayList<>();
        providerBeans.forEach((beanName, bean) -> {
            Class<?> target = AopUtils.getTargetClass(bean);
            if (!(bean instanceof FakeProvider) || !FAKE_PACKAGE.equals(target.getPackageName())) {
                violations.add("El bean '" + sanitize(beanName, MAX_NAME_LENGTH) + "' ("
                        + sanitize(target.getName(), MAX_NAME_LENGTH) + ") no es un proveedor fake de " + FAKE_PACKAGE);
            }
        });
        return violations;
    }

    /** Quita caracteres de control/formato (evita forjar líneas de log) y acota el largo. */
    static String sanitize(String text, int maxLength) {
        String clean = CONTROL_OR_FORMAT_CHARS.matcher(String.valueOf(text)).replaceAll("");
        return clean.length() > maxLength ? clean.substring(0, maxLength) + "..." : clean;
    }

    static boolean isAllowedJdbcUrl(String url) {
        Matcher matcher = JDBC_POSTGRES_URL.matcher(url.trim());
        if (!matcher.matches()) {
            return false;
        }
        String authority = matcher.group(1);
        if (authority.isEmpty() || authority.contains("@")) {
            return false; // sin host explícito pgjdbc usaría PGHOST del entorno; sin userinfo ambiguo
        }
        for (String hostPort : authority.split(",", -1)) {
            String host;
            String suffix;
            if (hostPort.startsWith("[")) {
                int end = hostPort.indexOf(']');
                if (end < 0) {
                    return false;
                }
                host = hostPort.substring(1, end);
                suffix = hostPort.substring(end + 1);
            } else {
                int colon = hostPort.indexOf(':');
                host = colon < 0 ? hostPort : hostPort.substring(0, colon);
                suffix = colon < 0 ? "" : hostPort.substring(colon);
            }
            if (!suffix.isEmpty() && !HOST_PORT_SUFFIX.matcher(suffix).matches()) {
                return false;
            }
            if (!ALLOWED_DB_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        String query = matcher.group(3);
        if (query != null && query.length() > 1) {
            for (String parameter : query.substring(1).split("&")) {
                String key = parameter.contains("=") ? parameter.substring(0, parameter.indexOf('=')) : parameter;
                try {
                    key = URLDecoder.decode(key, StandardCharsets.UTF_8);
                } catch (IllegalArgumentException malformed) {
                    return false;
                }
                if (DB_URL_HOST_OVERRIDE_PARAMS.contains(key.toLowerCase(Locale.ROOT))) {
                    return false; // pgjdbc permite redefinir el host por parámetro
                }
            }
        }
        return true;
    }

    /**
     * Forma canónica para comparar nombres de propiedad: solo letras y dígitos en mayúsculas. Así coinciden
     * {@code spring.mail.host}, {@code spring.ma-il.host}, {@code spring.mail[host]} y {@code SPRING_MAIL_HOST},
     * que el binder de Spring trata como la misma propiedad.
     */
    static String normalize(String propertyName) {
        return propertyName.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static Set<String> propertyNames(ConfigurableEnvironment environment) {
        Set<String> names = new TreeSet<>();
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                names.addAll(Arrays.asList(enumerable.getPropertyNames()));
            }
        }
        return names;
    }

    private static String safeGet(ConfigurableEnvironment environment, String name) {
        try {
            return environment.getProperty(name);
        } catch (RuntimeException unresolvable) {
            // Placeholders sin resolver: se considera presente para no dejar pasar configuración ambigua.
            return "<unresolvable>";
        }
    }
}
