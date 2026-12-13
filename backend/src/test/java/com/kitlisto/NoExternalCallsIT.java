package com.kitlisto;

import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.FileStorage;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.SubscriptionProvider;
import com.kitlisto.providers.WhatsAppLinkGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Caso 15 de docs/product/11_pruebas_aceptacion.md: los perfiles local, test y demo no realizan llamadas externas.
 *
 * <p>Complementa las reglas estaticas de ArchitectureRulesTest con una comprobacion dinamica: se instala un
 * {@link ProxySelector} global que registra todo intento de conexion saliente (sockets, JDBC, HttpClient,
 * URLConnection) mientras la aplicacion completa arranca, usa los cinco puertos y responde /actuator/health.
 * Las unicas conexiones admitidas son a la base de datos del contenedor y a loopback.
 *
 * <p>Limite conocido: no intercepta resoluciones DNS ni trafico de librerias nativas; el bloqueo de egress
 * en CI (docs/product/10_datos_ficticios_simulacion.md) sigue siendo recomendable.
 */
@Testcontainers
class NoExternalCallsIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");

    private ProxySelector original;
    private final List<URI> attempts = new CopyOnWriteArrayList<>();

    @BeforeEach
    void installRecorder() {
        original = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                attempts.add(uri);
                return List.of(Proxy.NO_PROXY);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
            }
        });
    }

    @AfterEach
    void restoreSelector() {
        ProxySelector.setDefault(original);
    }

    /**
     * Loopback, la base de datos del contenedor y las direcciones de la propia maquina: Tomcat se conecta a su
     * propia direccion al cerrar el puerto (desbloqueo del acceptor), y eso no es trafico externo.
     */
    private Set<String> allowedHosts() throws Exception {
        Set<String> allowed = new java.util.HashSet<>(List.of("localhost", "127.0.0.1", "::1", POSTGRES.getHost()));
        java.util.Enumeration<java.net.NetworkInterface> interfaces = java.net.NetworkInterface.getNetworkInterfaces();
        while (interfaces != null && interfaces.hasMoreElements()) {
            interfaces.nextElement().getInetAddresses().asIterator().forEachRemaining(address -> {
                String host = address.getHostAddress();
                allowed.add(host.contains("%") ? host.substring(0, host.indexOf('%')) : host);
            });
        }
        return allowed;
    }

    private static String hostOf(URI uri) {
        String host = String.valueOf(uri.getHost());
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    @Test
    void controlTheRecorderSeesRawSocketAndHttpClientAttempts() throws Exception {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 1), 500);
        } catch (IOException expectedRefused) {
            // el puerto 1 esta cerrado a proposito: solo interesa que el intento quede registrado
        }
        try {
            HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build().send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:1/")).build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (IOException expectedRefused) {
            // idem
        }

        assertThat(attempts).as("el detector debe registrar sockets y HttpClient")
                .anyMatch(u -> u.toString().startsWith("socket://127.0.0.1:1"))
                .anyMatch(u -> u.getScheme() != null && u.getScheme().startsWith("http"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test", "demo"})
    void applicationUsingAllPortsOnlyTalksToItsDatabase(String profile) throws Exception {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(KitListoApplication.class)
                .web(WebApplicationType.SERVLET)
                .profiles(profile)
                .run("--server.port=0",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword())) {

            context.getBean(PaymentProvider.class).charge(new PaymentProvider.Request(
                    UUID.randomUUID(), new BigDecimal("1000.00"), "ARS", "sin-red-" + profile));
            context.getBean(EmailSender.class).send(new EmailSender.Notification(
                    "demo@example.test", EmailSender.Template.NEW_MESSAGE_ACTIVITY, "/conversaciones/1"));
            context.getBean(WhatsAppLinkGenerator.class).generate("5493880000000", "Hola");
            FileStorage storage = context.getBean(FileStorage.class);
            storage.read(storage.store("image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47}).key());
            SubscriptionProvider subscriptions = context.getBean(SubscriptionProvider.class);
            subscriptions.activate(UUID.randomUUID(), "basic");
        }

        assertThat(attempts).as("la aplicacion debe haberse conectado al menos a su base de datos").isNotEmpty();
        Set<String> allowed = allowedHosts();
        assertThat(attempts).as("conexiones salientes fuera de la base de datos y de la propia maquina")
                .allSatisfy(uri -> assertThat(allowed).as("destino %s", uri).contains(hostOf(uri)));
        assertThat(attempts).as("la aplicacion no debe usar HTTP/HTTPS saliente")
                .noneMatch(u -> "http".equalsIgnoreCase(u.getScheme()) || "https".equalsIgnoreCase(u.getScheme()));
    }
}
