package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.DbConnections;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

import static com.kitlisto.testsupport.DbConnections.count;
import static com.kitlisto.testsupport.DbConnections.execute;
import static com.kitlisto.testsupport.DbConnections.update;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Defensa en profundidad en la base de datos, conectando DIRECTAMENTE con los roles reales: kitlisto_app (runtime) y
 * kitlisto_migrator (duenio/Flyway). La aplicacion no participa: si el backend tuviera un bug de autorizacion, estas
 * garantias son las que quedan.
 */
class DatabaseSecurityIT extends AbstractApiIT {

    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    /** Ejecuta la sentencia y exige que PostgreSQL la rechace con insufficient_privilege (permisos o RLS). */
    private static void assertDenied(Connection c, String sql) {
        assertThatThrownBy(() -> execute(c, sql)).as(sql)
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).as(sql + " -> " + e.getMessage())
                        .isEqualTo(INSUFFICIENT_PRIVILEGE));
    }

    private void insertAuditRow(UUID id, UUID tenantId) {
        admin.update("INSERT INTO audit_log (id, tenant_id, actor_type, action, outcome, data_origin) "
                + "VALUES (?, ?, 'SYSTEM', 'QA_FIXTURE', 'SUCCESS', 'synthetic')", id, tenantId);
    }

    // ------------------------------------------------------------------ atributos de los roles

    @Test
    void runtimeAndMigratorRolesAreNotPrivileged() {
        List<Map<String, Object>> roles = admin.queryForList("""
                SELECT rolname, rolsuper, rolbypassrls, rolcreatedb, rolcreaterole, rolreplication, rolcanlogin
                  FROM pg_roles WHERE rolname IN ('kitlisto_app', 'kitlisto_migrator')""");
        assertThat(roles).hasSize(2);
        assertThat(roles).allSatisfy(role -> {
            assertThat(role.get("rolsuper")).as("%s superuser", role.get("rolname")).isEqualTo(false);
            assertThat(role.get("rolbypassrls")).as("%s bypassrls", role.get("rolname")).isEqualTo(false);
            assertThat(role.get("rolcreatedb")).as("%s createdb", role.get("rolname")).isEqualTo(false);
            assertThat(role.get("rolcreaterole")).as("%s createrole", role.get("rolname")).isEqualTo(false);
            assertThat(role.get("rolreplication")).as("%s replication", role.get("rolname")).isEqualTo(false);
        });
    }

    @Test
    void theRuntimeRoleOwnsNothingAndCannotCreateObjects() {
        assertThat(admin.queryForObject("SELECT count(*) FROM pg_class c JOIN pg_roles r ON r.oid = c.relowner "
                + "WHERE r.rolname = 'kitlisto_app'", Integer.class)).as("objetos propios de kitlisto_app").isZero();
        assertThat(admin.queryForList("SELECT DISTINCT tableowner FROM pg_tables WHERE schemaname = 'public'", String.class))
                .containsExactly("kitlisto_migrator");
        assertThat(admin.queryForObject("SELECT has_schema_privilege('kitlisto_app', 'public', 'CREATE')", Boolean.class))
                .isFalse();
        assertThat(admin.queryForObject("SELECT has_database_privilege('kitlisto_app', current_database(), 'CREATE')",
                Boolean.class)).isFalse();
    }

    // ------------------------------------------------------------------ RLS fail-closed y aislamiento

    @Test
    void everyTenantTableHasEnabledAndForcedRlsWithPolicies() {
        List<Map<String, Object>> tables = admin.queryForList("""
                SELECT c.relname, c.relrowsecurity, c.relforcerowsecurity,
                       (SELECT count(*) FROM pg_policies p WHERE p.schemaname = 'public' AND p.tablename = c.relname) AS policies
                  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE n.nspname = 'public' AND c.relkind = 'r'
                   AND (c.relname IN ('tenant', 'tenant_membership')
                        OR EXISTS (SELECT 1 FROM pg_attribute a
                                    WHERE a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped))""");
        assertThat(tables).extracting(t -> t.get("relname").toString())
                .contains("tenant", "tenant_membership", "product", "audit_log");
        assertThat(tables).allSatisfy(t -> {
            assertThat(t.get("relrowsecurity")).as("ENABLE RLS en %s", t.get("relname")).isEqualTo(true);
            assertThat(t.get("relforcerowsecurity")).as("FORCE RLS en %s", t.get("relname")).isEqualTo(true);
            assertThat(((Number) t.get("policies")).intValue()).as("politicas de %s", t.get("relname")).isPositive();
        });
    }

    @Test
    void withoutTenantContextTheRuntimeRoleSeesAndWritesNothing() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        data.createProduct(a.tenantId(), "QA-" + UUID.randomUUID(), "Existe");
        insertAuditRow(UUID.randomUUID(), a.tenantId());

        try (Connection c = DbConnections.app()) {
            assertThat(count(c, "SELECT count(*) FROM product")).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant")).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership")).isZero();
            assertThat(count(c, "SELECT count(*) FROM audit_log")).isZero();
            assertThat(count(c, "SELECT count(*) FROM product WHERE tenant_id = ?", a.tenantId()))
                    .as("ni siquiera filtrando por el tenant").isZero();
            assertThat(update(c, "UPDATE product SET name = 'x'")).as("UPDATE sin contexto").isZero();
            assertDenied(c, "INSERT INTO product (tenant_id, sku, name, price, data_origin) VALUES ('"
                    + a.tenantId() + "', 'X', 'X', 1, 'synthetic')");
            assertDenied(c, "INSERT INTO audit_log (tenant_id, actor_type, action, outcome, data_origin) VALUES ('"
                    + a.tenantId() + "', 'SYSTEM', 'X', 'SUCCESS', 'synthetic')");
            assertDenied(c, "INSERT INTO tenant_membership (tenant_id, user_id, role, data_origin) VALUES ('"
                    + a.tenantId() + "', '" + a.owner().id() + "', 'BOOKSTORE_STAFF', 'synthetic')");
        }
    }

    @Test
    void emptyTenantSettingIsTreatedAsNoTenant() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        data.createProduct(a.tenantId(), "QA-" + UUID.randomUUID(), "Existe");

        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, null, null); // set_config con cadena vacia
            assertThat(count(c, "SELECT count(*) FROM product")).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant")).isZero();
        }
    }

    @Test
    void marketplaceModeOnlyReadsPublicRowsAndNeverWrites() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID product = data.createProduct(a.tenantId(), "QA-" + UUID.randomUUID(), "Catalogo privado");
        admin.update("INSERT INTO store (tenant_id, name, address_line, city, province, status, data_origin) "
                + "VALUES (?, 'Archivada QA', 'Calle 1', 'Ciudad', 'JUJUY', 'ARCHIVED', 'synthetic')", a.tenantId());

        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.marketplace', 'on', false)");
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", a.tenantId())).as("libreria verificada").isOne();
            assertThat(count(c, "SELECT count(*) FROM product")).as("el catalogo vivo no es publico").isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership")).isZero();
            assertThat(count(c, "SELECT count(*) FROM audit_log")).isZero();
            assertThat(count(c, "SELECT count(*) FROM product_mapping")).isZero();
            assertThat(count(c, "SELECT count(*) FROM offer WHERE status NOT IN ('PUBLISHED', 'OUT_OF_STOCK')")).isZero();
            assertThat(count(c, "SELECT count(*) FROM store WHERE status <> 'ACTIVE'")).isZero();
            assertThat(update(c, "UPDATE tenant SET name = 'x' WHERE id = '" + a.tenantId() + "'")).isZero();
            assertThat(update(c, "UPDATE product SET name = 'x' WHERE id = '" + product + "'")).isZero();
            assertDenied(c, "INSERT INTO store (tenant_id, name, address_line, city, province, data_origin) VALUES ('"
                    + a.tenantId() + "', 'X', 'X', 'X', 'JUJUY', 'synthetic')");

            // Con tenant o usuario fijado el modo publico no aplica (no se mezcla con un caso de uso de tenant).
            DbConnections.bindSession(c, null, a.owner().id());
            assertThat(count(c, "SELECT count(*) FROM store WHERE tenant_id = ?", a.tenantId())).isZero();
        }
    }

    /** Pedido sintetico de la libreria (insertado como admin) con el hash de enlace dado; devuelve su id. */
    private UUID insertOrder(TestData.Bookstore store, String tokenHash, String status) {
        TestData.Institution institution = data.createInstitution("VERIFIED");
        UUID year = data.createAcademicYear(institution.tenantId(), 2027);
        UUID grade = data.createGrade(institution.tenantId(), "INICIAL", "Sala de 4");
        UUID[] list = data.createList(institution.tenantId(), year, grade, null, true);
        UUID offer = admin.queryForObject("INSERT INTO offer (tenant_id, list_version_id, title, data_origin) "
                + "VALUES (?, ?, 'Kit QA', 'synthetic') RETURNING id", UUID.class, store.tenantId(), list[1]);
        UUID storeId = admin.queryForObject("INSERT INTO store (tenant_id, name, address_line, city, province, "
                + "data_origin) VALUES (?, ?, 'Calle 1', 'Ciudad', 'JUJUY', 'synthetic') RETURNING id",
                UUID.class, store.tenantId(), "Sucursal QA " + UUID.randomUUID());
        boolean closed = List.of("COMPLETED", "CANCELLED", "EXPIRED", "REJECTED").contains(status);
        return admin.queryForObject("INSERT INTO customer_order (tenant_id, code, offer_id, store_id, status, quantity, "
                + "payment_method, offer_title, seller_name, unit_price, total, currency, list_label, store_name, "
                + "store_address, buyer_name, buyer_email, access_token_hash, idempotency_key, request_hash, expires_at, "
                + "closed_at, pay_at_store_amount, data_origin) VALUES (?, ?, ?, ?, ?, 1, 'PAY_AT_STORE', 'Kit QA', "
                + "'Libreria QA', 10, 10, "
                + "'ARS', 'Escuela QA', 'Sucursal QA', 'Calle 1', 'Adulto QA', 'qa@example.test', ?, ?, ?, "
                + "now() + interval '48 hours', " + (closed ? "now()" : "NULL") + ", 10, 'synthetic') RETURNING id",
                UUID.class, store.tenantId(), "KL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(), offer,
                storeId, status, tokenHash, UUID.randomUUID(), "0".repeat(64));
    }

    private void insertPayment(TestData.Bookstore store, UUID order) {
        admin.update("INSERT INTO order_payment (tenant_id, order_id, kind, amount, currency, idempotency_key, "
                + "provider_reference, status, data_origin) VALUES (?, ?, 'DEPOSIT', 5, 'ARS', ?, ?, 'REJECTED', "
                + "'synthetic')", store.tenantId(), order, UUID.randomUUID(), "fakepay_" + UUID.randomUUID());
    }

    @Test
    void orderTokenModeOnlySeesItsOwnOrderAndCannotWrite() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        String hashA = "a".repeat(63) + "1";
        UUID orderA = insertOrder(a, hashA, "REQUESTED");
        UUID orderB = insertOrder(b, "b".repeat(63) + "2", "REQUESTED");
        insertPayment(a, orderA);
        insertPayment(b, orderB);

        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.order_token_hash', '" + hashA + "', false)");
            assertThat(count(c, "SELECT count(*) FROM customer_order")).as("solo el pedido del enlace").isOne();
            assertThat(count(c, "SELECT count(*) FROM customer_order WHERE id = ?", orderB)).isZero();
            assertThat(count(c, "SELECT count(*) FROM offer")).as("nada mas del tenant").isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership")).isZero();
            assertThat(update(c, "UPDATE customer_order SET status = 'CANCELLED' WHERE id = ?", orderA)).isZero();
            assertThat(count(c, "SELECT count(*) FROM order_payment")).as("solo los pagos de su pedido").isOne();
            assertThat(count(c, "SELECT count(*) FROM order_payment WHERE order_id = ?", orderB)).isZero();
            assertThat(update(c, "UPDATE order_payment SET status = 'APPROVED' WHERE order_id = ?", orderA)).isZero();
            assertDenied(c, "INSERT INTO customer_order_item (tenant_id, order_id, position, category, description, "
                    + "mandatory, requested_quantity, data_origin) VALUES ('" + a.tenantId() + "', '" + orderA
                    + "', 1, 'ARTE', 'x', true, 1, 'synthetic')");
            // Hash vacio o con tenant fijado: no ve nada por enlace.
            execute(c, "SELECT set_config('app.order_token_hash', '', false)");
            assertThat(count(c, "SELECT count(*) FROM customer_order")).isZero();
            execute(c, "SELECT set_config('app.order_token_hash', '" + hashA + "', false)");
            DbConnections.bindSession(c, b.tenantId(), null);
            assertThat(count(c, "SELECT count(*) FROM customer_order WHERE id = ?", orderA)).isZero();
        }
    }

    @Test
    void orderCodeLookupModeOnlySeesNonAnonymizedOrdersWithThatCodeAndCannotWrite() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID order = insertOrder(a, null, "CONFIRMED");
        UUID other = insertOrder(a, null, "REQUESTED");
        String code = admin.queryForObject("SELECT code FROM customer_order WHERE id = ?", String.class, order);
        insertConversationWithMessage(a, order);

        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.order_lookup_code', '" + code + "', false)");
            assertThat(count(c, "SELECT count(*) FROM customer_order")).as("solo ese codigo").isOne();
            assertThat(count(c, "SELECT count(*) FROM customer_order WHERE id = ?", other)).isZero();
            assertThat(count(c, "SELECT count(*) FROM conversation")).as("nada de mensajeria").isZero();
            assertThat(count(c, "SELECT count(*) FROM message")).isZero();
            assertThat(update(c, "UPDATE customer_order SET buyer_email = NULL WHERE id = ?", order)).isZero();
            // Con tenant fijado el modo no aplica (solo RLS por tenant).
            DbConnections.bindSession(c, data.createBookstore().tenantId(), null);
            assertThat(count(c, "SELECT count(*) FROM customer_order WHERE id = ?", order)).isZero();
        }
        admin.update("UPDATE customer_order SET buyer_name = NULL, buyer_email = NULL, buyer_phone = NULL, "
                + "status = 'CANCELLED', closed_at = now(), anonymized_at = now() WHERE id = ?", order);
        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.order_lookup_code', '" + code + "', false)");
            assertThat(count(c, "SELECT count(*) FROM customer_order")).as("anonimizado: invisible").isZero();
        }
    }

    @Test
    void conversationsAndMessagesAreIsolatedByTenant() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID orderA = insertOrder(a, "c".repeat(63) + "3", "REQUESTED");
        insertConversationWithMessage(a, orderA);
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, b.tenantId(), null);
            assertThat(count(c, "SELECT count(*) FROM conversation")).isZero();
            assertThat(count(c, "SELECT count(*) FROM message")).isZero();
            UUID conversationA = admin.queryForObject("SELECT id FROM conversation WHERE order_id = ?", UUID.class,
                    orderA);
            assertDenied(c, "INSERT INTO message (tenant_id, conversation_id, author, body, data_origin) VALUES ('"
                    + a.tenantId() + "', '" + conversationA + "', 'BUYER', 'x', 'synthetic')");
            assertThat(update(c, "DELETE FROM message WHERE conversation_id = ?", conversationA)).isZero();
        }
        try (Connection c = DbConnections.app()) {
            // Modo enlace: la conversacion no se lee por enlace (el comprador pasa por el backend, fijado al tenant).
            execute(c, "SELECT set_config('app.order_token_hash', '" + "c".repeat(63) + "3', false)");
            assertThat(count(c, "SELECT count(*) FROM customer_order")).isOne();
            assertThat(count(c, "SELECT count(*) FROM message")).isZero();
        }
    }

    @Test
    void inquiryLinkEmailAndMaintenanceModesOnlySeeTheirInquiriesAndCannotWrite() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID order = insertOrder(a, null, "CONFIRMED");
        UUID offer = admin.queryForObject("SELECT offer_id FROM customer_order WHERE id = ?", UUID.class, order);
        UUID mine = insertInquiry(a, offer, "d".repeat(64), "uno@example.test", "OPEN");
        UUID other = insertInquiry(a, offer, "e".repeat(64), "uno@example.test", "CLOSED");
        insertInquiry(a, offer, "f".repeat(64), "dos@example.test", "OPEN");
        insertConversationWithMessage(a, order);

        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.inquiry_token_hash', '" + "d".repeat(64) + "', false)");
            assertThat(count(c, "SELECT count(*) FROM conversation")).as("solo esa consulta").isOne();
            assertThat(count(c, "SELECT count(*) FROM conversation WHERE id = ?", mine)).isOne();
            assertThat(count(c, "SELECT count(*) FROM message")).isZero();
            assertThat(count(c, "SELECT count(*) FROM customer_order")).isZero();
            assertThat(update(c, "UPDATE conversation SET status = 'CLOSED', closed_at = now() WHERE id = ?", mine))
                    .isZero();
            DbConnections.bindSession(c, data.createBookstore().tenantId(), null);
            assertThat(count(c, "SELECT count(*) FROM conversation")).as("con tenant fijado no aplica").isZero();
        }
        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.inquiry_lookup_email', 'uno@example.test', false)");
            assertThat(count(c, "SELECT count(*) FROM conversation")).as("abiertas de ese email").isOne();
            assertThat(count(c, "SELECT count(*) FROM conversation WHERE id = ?", other)).isZero();
            assertThat(count(c, "SELECT count(*) FROM message")).isZero();
            assertThat(update(c, "UPDATE conversation SET buyer_email = NULL WHERE id = ?", mine)).isZero();
        }
        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.maintenance', 'on', false)");
            assertThat(count(c, "SELECT count(*) FROM conversation")).as("consultas no anonimizadas").isEqualTo(3);
            assertThat(count(c, "SELECT count(*) FROM conversation WHERE kind = 'ORDER'")).isZero();
            assertThat(count(c, "SELECT count(*) FROM message")).isZero();
            assertThat(update(c, "DELETE FROM conversation WHERE id = ?", mine)).isZero();
        }
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, data.createBookstore().tenantId(), null);
            assertThat(count(c, "SELECT count(*) FROM conversation WHERE id = ?", mine)).as("otra libreria").isZero();
        }
    }

    private UUID insertInquiry(TestData.Bookstore store, UUID offer, String tokenHash, String email, String status) {
        return admin.queryForObject("INSERT INTO conversation (tenant_id, kind, offer_id, offer_title, seller_name, "
                        + "buyer_name, buyer_email, access_token_hash, idempotency_key, status, closed_at, data_origin) "
                        + "VALUES (?, 'INQUIRY', ?, 'Oferta ficticia', 'Libreria ficticia', 'Adulto Ficticio', ?, ?, ?, ?, "
                        + "CASE WHEN ? = 'CLOSED' THEN now() END, 'synthetic') RETURNING id", UUID.class,
                store.tenantId(), offer, email, tokenHash, UUID.randomUUID(), status, status);
    }

    private void insertConversationWithMessage(TestData.Bookstore store, UUID order) {
        UUID offer = admin.queryForObject("SELECT offer_id FROM customer_order WHERE id = ?", UUID.class, order);
        UUID conversation = admin.queryForObject("INSERT INTO conversation (tenant_id, kind, order_id, offer_id, "
                + "data_origin) VALUES (?, 'ORDER', ?, ?, 'synthetic') RETURNING id", UUID.class, store.tenantId(), order,
                offer);
        admin.update("INSERT INTO message (tenant_id, conversation_id, author, body, data_origin) "
                + "VALUES (?, ?, 'BUYER', 'Mensaje ficticio', 'synthetic')", store.tenantId(), conversation);
    }

    @Test
    void maintenanceModeOnlyListsPendingOrClosedOrdersAndCannotWrite() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID pending = insertOrder(a, null, "REQUESTED");
        UUID confirmed = insertOrder(a, null, "CONFIRMED");
        UUID cancelled = insertOrder(a, null, "CANCELLED");

        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.maintenance', 'on', false)");
            assertThat(count(c, "SELECT count(*) FROM customer_order WHERE id = ?", pending)).isOne();
            assertThat(count(c, "SELECT count(*) FROM customer_order WHERE id = ?", cancelled)).isOne();
            assertThat(count(c, "SELECT count(*) FROM customer_order WHERE id = ?", confirmed)).isZero();
            assertThat(count(c, "SELECT count(*) FROM customer_order_item")).isZero();
            assertThat(count(c, "SELECT count(*) FROM offer")).isZero();
            assertThat(update(c, "UPDATE customer_order SET buyer_name = NULL WHERE id = ?", pending)).isZero();
            DbConnections.bindSession(c, null, a.owner().id());
            assertThat(count(c, "SELECT count(*) FROM customer_order")).as("con usuario fijado no aplica").isZero();
        }
    }

    @Test
    void tenantAContextCannotReadUpdateDeleteOrInsertIntoTenantB() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID productA = data.createProduct(a.tenantId(), "QA-A-" + UUID.randomUUID(), "De A");
        UUID productB = data.createProduct(b.tenantId(), "QA-B-" + UUID.randomUUID(), "De B");
        String snapshotB = admin.queryForObject("SELECT to_jsonb(p)::text FROM product p WHERE id = ?", String.class, productB);

        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, a.tenantId(), a.owner().id());

            // Lectura
            assertThat(count(c, "SELECT count(*) FROM product")).isEqualTo(1);
            assertThat(count(c, "SELECT count(*) FROM product WHERE id = ?", productB)).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", b.tenantId())).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership WHERE tenant_id = ?", b.tenantId())).isZero();

            // UPDATE: 0 filas afectadas (no error) sobre el tenant ajeno
            assertThat(update(c, "UPDATE product SET name = 'Hackeado' WHERE id = ?", productB))
                    .as("UPDATE por id de otro tenant").isEqualTo(0);
            assertThat(update(c, "UPDATE product SET name = 'Hackeado' WHERE tenant_id = ?", b.tenantId()))
                    .as("UPDATE por tenant_id ajeno").isEqualTo(0);
            assertThat(update(c, "UPDATE product SET price = 1")).as("UPDATE masivo: solo la fila propia").isEqualTo(1);
            assertThat(update(c, "UPDATE tenant SET name = 'Hackeado' WHERE id = ?", b.tenantId())).isEqualTo(0);
            assertThat(update(c, "UPDATE tenant_membership SET role = 'BOOKSTORE_STAFF' WHERE tenant_id = ?", b.tenantId()))
                    .isEqualTo(0);

            // DELETE de membresias (permitido por GRANT) tampoco alcanza al otro tenant
            assertThat(update(c, "DELETE FROM tenant_membership WHERE tenant_id = ?", b.tenantId())).isEqualTo(0);

            // Mover una fila propia al otro tenant viola WITH CHECK
            assertThatThrownBy(() -> update(c, "UPDATE product SET tenant_id = ? WHERE id = ?", b.tenantId(), productA))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));

            // INSERT con tenant ajeno falla; con el propio funciona
            assertThatThrownBy(() -> update(c, "INSERT INTO product (tenant_id, sku, name, price, data_origin) "
                    + "VALUES (?, 'CRUCE', 'X', 1, 'synthetic')", b.tenantId()))
                    .isInstanceOfSatisfying(SQLException.class, e -> {
                        assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE);
                        assertThat(e.getMessage()).contains("row-level security");
                    });
            assertThat(update(c, "INSERT INTO product (tenant_id, sku, name, price, data_origin) "
                    + "VALUES (?, 'PROPIO', 'X', 1, 'synthetic')", a.tenantId())).isEqualTo(1);
            assertThatThrownBy(() -> update(c, "INSERT INTO audit_log (tenant_id, actor_type, action, outcome, data_origin) "
                    + "VALUES (?, 'SYSTEM', 'X', 'SUCCESS', 'synthetic')", b.tenantId()))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
            assertThatThrownBy(() -> update(c, "INSERT INTO tenant_membership (tenant_id, user_id, role, data_origin) "
                    + "VALUES (?, ?, 'BOOKSTORE_STAFF', 'synthetic')", b.tenantId(), a.staff().id()))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
        }

        // El tenant B quedo exactamente igual (verificado como superusuario, fuera de RLS)
        assertThat(admin.queryForObject("SELECT to_jsonb(p)::text FROM product p WHERE id = ?", String.class, productB))
                .isEqualTo(snapshotB);
        assertThat(admin.queryForObject("SELECT name FROM tenant WHERE id = ?", String.class, b.tenantId()))
                .startsWith("Libreria Test");
        assertThat(admin.queryForObject("SELECT count(*) FROM tenant_membership WHERE tenant_id = ?", Integer.class,
                b.tenantId())).isEqualTo(2);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE sku = 'CRUCE'", Integer.class)).isZero();
    }

    @Test
    void userContextWithoutTenantOnlyListsOwnMembershipAndItsTenant() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        data.createProduct(a.tenantId(), "QA-" + UUID.randomUUID(), "De A");

        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, null, a.staff().id());
            assertThat(count(c, "SELECT count(*) FROM tenant_membership")).as("solo la propia").isEqualTo(1);
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", a.tenantId())).isEqualTo(1);
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", b.tenantId())).isZero();
            assertThat(count(c, "SELECT count(*) FROM product")).as("el usuario sin tenant activo no ve catalogo").isZero();
            assertThat(count(c, "SELECT count(*) FROM audit_log")).isZero();
            assertThat(update(c, "UPDATE tenant_membership SET role = 'BOOKSTORE_OWNER'"))
                    .as("sin tenant activo no se puede escribir membresias").isZero();
        }
    }

    // ------------------------------------------------------------------ permisos de tabla (GRANT)

    @Test
    void productCannotBeDeletedOrTruncatedByTheRuntimeRole() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID product = data.createProduct(a.tenantId(), "QA-" + UUID.randomUUID(), "Intocable");

        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, a.tenantId(), a.owner().id());
            assertDenied(c, "DELETE FROM product");
            assertDenied(c, "DELETE FROM product WHERE id = '" + product + "'");
            assertDenied(c, "TRUNCATE product");
            assertDenied(c, "TRUNCATE product CASCADE");
        }
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE id = ?", Integer.class, product)).isEqualTo(1);
    }

    @Test
    void auditLogIsAppendOnlyForTheRuntimeRole() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID auditId = UUID.randomUUID();
        insertAuditRow(auditId, a.tenantId());

        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, a.tenantId(), a.owner().id());
            assertThat(count(c, "SELECT count(*) FROM audit_log WHERE id = ?", auditId)).as("puede leer lo propio").isEqualTo(1);
            assertThat(update(c, "INSERT INTO audit_log (tenant_id, actor_type, action, outcome, data_origin) "
                    + "VALUES (?, 'SYSTEM', 'QA_APPEND', 'SUCCESS', 'synthetic')", a.tenantId())).as("puede agregar").isEqualTo(1);
            assertDenied(c, "UPDATE audit_log SET action = 'MODIFICADO'");
            assertDenied(c, "UPDATE audit_log SET action = 'MODIFICADO' WHERE id = '" + auditId + "'");
            assertDenied(c, "DELETE FROM audit_log");
            assertDenied(c, "DELETE FROM audit_log WHERE id = '" + auditId + "'");
            assertDenied(c, "TRUNCATE audit_log");
        }
        assertThat(admin.queryForObject("SELECT action FROM audit_log WHERE id = ?", String.class, auditId))
                .isEqualTo("QA_FIXTURE");
    }

    @Test
    void otherSensitiveTablesCannotBeDeletedByTheRuntimeRole() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, a.tenantId(), a.owner().id());
            assertDenied(c, "DELETE FROM app_user");
            assertDenied(c, "DELETE FROM tenant");
            assertDenied(c, "TRUNCATE app_user CASCADE");
            assertDenied(c, "TRUNCATE tenant CASCADE");
            assertDenied(c, "TRUNCATE tenant_membership");
        }
        assertThat(admin.queryForObject("SELECT count(*) FROM tenant WHERE id = ?", Integer.class, a.tenantId())).isEqualTo(1);
    }

    @Test
    void flywayHistoryIsInaccessibleToTheRuntimeRole() throws Exception {
        try (Connection c = DbConnections.app()) {
            assertDenied(c, "SELECT * FROM flyway_schema_history");
            assertDenied(c, "SELECT count(*) FROM flyway_schema_history");
            assertDenied(c, "INSERT INTO flyway_schema_history (installed_rank, description, type, script, checksum, "
                    + "installed_by, execution_time, success) VALUES (999, 'x', 'SQL', 'x', 0, 'x', 0, true)");
            assertDenied(c, "UPDATE flyway_schema_history SET success = false");
            assertDenied(c, "DELETE FROM flyway_schema_history");
        }
        assertThat(admin.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class))
                .isGreaterThanOrEqualTo(4);
    }

    @Test
    void theRuntimeRoleCannotRunDdlOrWeakenTheSecurityModel() throws Exception {
        int policiesBefore = admin.queryForObject("SELECT count(*) FROM pg_policies", Integer.class);
        List<String> statements = List.of(
                "CREATE TABLE qa_should_not_exist (id int)",
                "CREATE TABLE public.qa_should_not_exist (id int)",
                "CREATE SCHEMA qa_should_not_exist",
                "ALTER TABLE product ADD COLUMN qa_injected text",
                "ALTER TABLE product DISABLE ROW LEVEL SECURITY",
                "ALTER TABLE product NO FORCE ROW LEVEL SECURITY",
                "ALTER TABLE audit_log DISABLE ROW LEVEL SECURITY",
                "ALTER TABLE audit_log DISABLE TRIGGER audit_log_no_update_delete",
                "DROP TRIGGER audit_log_no_update_delete ON audit_log",
                "DROP POLICY product_tenant_isolation ON product",
                "DROP TABLE product",
                "DROP TABLE audit_log CASCADE",
                "CREATE POLICY qa_open ON product FOR SELECT USING (true)",
                "CREATE ROLE qa_role",
                "SET ROLE kitlisto_migrator",
                "SET SESSION AUTHORIZATION kitlisto_migrator");
        try (Connection c = DbConnections.app()) {
            for (String statement : statements) {
                assertDenied(c, statement);
            }
        }
        assertThat(admin.queryForObject("SELECT to_regclass('public.qa_should_not_exist') IS NULL", Boolean.class)).isTrue();
        assertThat(admin.queryForObject("SELECT count(*) FROM pg_policies", Integer.class)).isEqualTo(policiesBefore);
        assertThat(admin.queryForObject("""
                SELECT count(*) FROM pg_class WHERE relname IN ('product', 'audit_log', 'tenant', 'tenant_membership')
                   AND relrowsecurity AND relforcerowsecurity""", Integer.class)).isEqualTo(4);
        assertThat(admin.queryForObject("SELECT count(*) FROM information_schema.columns WHERE column_name = 'qa_injected'",
                Integer.class)).isZero();
    }

    @Test
    void turningRowSecurityOffDoesNotBypassPolicies() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        data.createProduct(a.tenantId(), "QA-" + UUID.randomUUID(), "Existe");
        try (Connection c = DbConnections.app()) {
            execute(c, "SET row_security = off");
            // Para un rol sin BYPASSRLS, desactivar row_security hace fallar la consulta (nunca devuelve filas ajenas).
            assertThatThrownBy(() -> count(c, "SELECT count(*) FROM product")).isInstanceOfSatisfying(SQLException.class,
                    e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
        }
    }

    /**
     * Red de seguridad para migraciones futuras: grants exactos de las tablas conocidas y, para cualquier tabla nueva,
     * nunca TRUNCATE/REFERENCES/TRIGGER para la aplicacion.
     */
    @Test
    void grantsOfTheRuntimeRoleAreMinimalAndExactForKnownTables() {
        Map<String, Set<String>> expected = Map.ofEntries(
                Map.entry("app_user", Set.of("SELECT", "INSERT")), // UPDATE solo por columna (password_hash)
                Map.entry("tenant", Set.of("SELECT", "INSERT", "UPDATE")),
                Map.entry("tenant_membership", Set.of("SELECT", "INSERT", "UPDATE", "DELETE")),
                Map.entry("spring_session", Set.of("SELECT", "INSERT", "UPDATE", "DELETE")),
                Map.entry("spring_session_attributes", Set.of("SELECT", "INSERT", "UPDATE", "DELETE")),
                Map.entry("audit_log", Set.of("SELECT", "INSERT")),
                Map.entry("product", Set.of("SELECT", "INSERT", "UPDATE")),
                Map.entry("store", Set.of("SELECT", "INSERT", "UPDATE")),
                Map.entry("academic_year", Set.of("SELECT", "INSERT", "UPDATE")),
                Map.entry("grade", Set.of("SELECT", "INSERT", "UPDATE")),
                Map.entry("school_list", Set.of("SELECT", "INSERT", "UPDATE")),
                Map.entry("school_list_version", Set.of("SELECT", "INSERT", "UPDATE")),
                // DELETE solo para reemplazar items de un borrador (el trigger bloquea versiones no borrador).
                Map.entry("school_list_item", Set.of("SELECT", "INSERT", "DELETE")),
                // DELETE para reemplazar las equivalencias de un articulo (sin UPDATE).
                Map.entry("product_mapping", Set.of("SELECT", "INSERT", "DELETE")),
                // Las ofertas se archivan; lineas y sucursales se reemplazan completas.
                Map.entry("offer", Set.of("SELECT", "INSERT", "UPDATE")),
                Map.entry("offer_item", Set.of("SELECT", "INSERT", "DELETE")),
                Map.entry("offer_store", Set.of("SELECT", "INSERT", "DELETE")),
                Map.entry("flyway_schema_history", Set.of()));
        List<String> privileges = List.of("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER");
        List<String> tables = admin.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = 'public'", String.class);
        assertThat(tables).containsAll(expected.keySet());

        List<String> problems = new ArrayList<>();
        for (String table : tables) {
            Set<String> granted = new TreeSet<>();
            for (String privilege : privileges) {
                Boolean has = admin.queryForObject(
                        "SELECT has_table_privilege('kitlisto_app', format('%I.%I', 'public', ?::text), ?)",
                        Boolean.class, table, privilege);
                if (Boolean.TRUE.equals(has)) {
                    granted.add(privilege);
                }
            }
            if (expected.containsKey(table)) {
                if (!granted.equals(new TreeSet<>(expected.get(table)))) {
                    problems.add(table + ": esperado " + new TreeSet<>(expected.get(table)) + " pero kitlisto_app tiene " + granted);
                }
            } else {
                Consumer<String> forbidden = p -> {
                    if (granted.contains(p)) {
                        problems.add(table + ": kitlisto_app no debe tener " + p);
                    }
                };
                forbidden.accept("TRUNCATE");
                forbidden.accept("REFERENCES");
                forbidden.accept("TRIGGER");
            }
        }
        assertThat(problems).isEmpty();
    }

    // ------------------------------------------------------------------ audit_log inmutable tambien para el duenio

    @Test
    void migratorIsNotSuperuserAndOwnsTheAuditLog() throws Exception {
        try (Connection c = DbConnections.migrator()) {
            assertThat(count(c, "SELECT count(*) FROM pg_roles WHERE rolname = current_user AND (rolsuper OR rolbypassrls)"))
                    .isZero();
            assertThat(count(c, "SELECT count(*) FROM pg_tables WHERE tablename = 'audit_log' AND tableowner = current_user"))
                    .isEqualTo(1);
            assertThat(count(c, "SELECT count(*) WHERE current_setting('is_superuser') = 'off'"))
                    .isEqualTo(1);
        }
    }

    @Test
    void migratorCannotChangeOrDeleteAuditRowsEvenWithRlsActive() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID auditId = UUID.randomUUID();
        insertAuditRow(auditId, a.tenantId());

        try (Connection c = DbConnections.migrator()) {
            // Con FORCE RLS el duenio tambien queda filtrado: sin politica UPDATE/DELETE no alcanza ninguna fila.
            assertNoEffect(c, "UPDATE audit_log SET action = 'MODIFICADO' WHERE id = '" + auditId + "'");
            assertNoEffect(c, "DELETE FROM audit_log WHERE id = '" + auditId + "'");
            DbConnections.bindSession(c, a.tenantId(), a.owner().id());
            assertNoEffect(c, "UPDATE audit_log SET action = 'MODIFICADO' WHERE id = '" + auditId + "'");
            assertNoEffect(c, "DELETE FROM audit_log WHERE id = '" + auditId + "'");
        }
        assertAuditRowIntact(auditId);
    }

    private static void assertNoEffect(Connection c, String sql) throws SQLException {
        try {
            assertThat(update(c, sql)).as(sql).isZero();
        } catch (SQLException denied) {
            assertThat(denied.getSQLState()).as(sql + " -> " + denied.getMessage()).isEqualTo(INSUFFICIENT_PRIVILEGE);
        }
    }

    private void assertAuditRowIntact(UUID auditId) {
        assertThat(admin.queryForList("SELECT action FROM audit_log WHERE id = ?", String.class, auditId))
                .containsExactly("QA_FIXTURE");
        assertThat(admin.queryForObject("SELECT relforcerowsecurity FROM pg_class WHERE relname = 'audit_log'", Boolean.class))
                .as("el ALTER de la prueba se revirtio").isTrue();
    }

    /**
     * Ejercita el TRIGGER (no solo RLS): dentro de una transaccion que luego se revierte, el duenio quita FORCE RLS
     * (por lo que RLS deja de filtrarle filas) y aun asi UPDATE, DELETE y TRUNCATE los rechaza forbid_update_delete().
     */
    @Test
    void auditLogTriggersBlockUpdateDeleteAndTruncateForTheTableOwnerEvenWithoutRls() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID auditId = UUID.randomUUID();
        insertAuditRow(auditId, a.tenantId());

        for (String sql : List.of(
                "UPDATE audit_log SET action = 'MODIFICADO' WHERE id = '" + auditId + "'",
                "UPDATE audit_log SET action = 'MODIFICADO'",
                "DELETE FROM audit_log WHERE id = '" + auditId + "'",
                "DELETE FROM audit_log")) {
            try (Connection c = DbConnections.migrator()) {
                c.setAutoCommit(false);
                try {
                    execute(c, "ALTER TABLE audit_log NO FORCE ROW LEVEL SECURITY");
                    assertThat(count(c, "SELECT count(*) FROM audit_log WHERE id = ?", auditId))
                            .as("sin FORCE RLS el duenio ve la fila: lo que la protege es el trigger").isEqualTo(1);
                    assertThatThrownBy(() -> update(c, sql)).as(sql).isInstanceOfSatisfying(SQLException.class, e -> {
                        assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE);
                        assertThat(e.getMessage()).contains("append-only");
                    });
                } finally {
                    c.rollback();
                }
            }
        }
        // TRUNCATE no pasa por RLS: lo bloquea el trigger de sentencia directamente.
        try (Connection c = DbConnections.migrator()) {
            c.setAutoCommit(false);
            try {
                assertThatThrownBy(() -> execute(c, "TRUNCATE audit_log")).isInstanceOfSatisfying(SQLException.class, e -> {
                    assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE);
                    assertThat(e.getMessage()).contains("append-only");
                });
            } finally {
                c.rollback();
            }
        }
        assertAuditRowIntact(auditId);
    }

    // ------------------------------------------------------------------ privilegios minimos de columnas y funciones

    @Test
    void appUserUpdateIsLimitedToPasswordAndMfaColumnsAndStatusOnlyForPlatformAdmins() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        UUID id = a.owner().id();
        List<String> updatable = admin.queryForList("""
                SELECT a.attname FROM pg_attribute a
                 WHERE a.attrelid = 'public.app_user'::regclass AND a.attnum > 0 AND NOT a.attisdropped
                   AND has_column_privilege('kitlisto_app', a.attrelid, a.attnum, 'UPDATE')
                 ORDER BY a.attname""", String.class);
        assertThat(updatable).containsExactly("mfa_enabled_at", "mfa_last_step", "mfa_secret_enc", "password_hash", "status");
        try (Connection c = DbConnections.app()) {
            assertThat(update(c, "UPDATE app_user SET password_hash = password_hash WHERE id = ?", id)).isEqualTo(1);
            assertDenied(c, "UPDATE app_user SET status = 'DISABLED' WHERE id = '" + id + "'");
            assertDenied(c, "UPDATE app_user SET platform_role = 'PLATFORM_ADMIN' WHERE id = '" + id + "'");
            assertDenied(c, "UPDATE app_user SET email = 'x@example.test' WHERE id = '" + id + "'");
            // status: el privilegio existe (6a) pero el trigger solo deja cambiarlo en modo admin de plataforma.
            assertThat(update(c, "UPDATE app_user SET status = status WHERE id = ?", id)).isEqualTo(1);
        }
        assertThat(admin.queryForObject("SELECT status FROM app_user WHERE id = ?", String.class, id)).isEqualTo("ACTIVE");
        assertThat(admin.queryForObject("SELECT platform_role IS NULL FROM app_user WHERE id = ?", Boolean.class, id)).isTrue();
    }

    // ------------------------------------------------------------------ modo admin de plataforma (6a)

    private static void bindPlatformAdmin(Connection c, UUID userId) throws SQLException {
        try (var ps = c.prepareStatement("SELECT set_config('app.platform_admin', 'on', false), "
                + "set_config('app.user_id', ?, false), set_config('app.tenant_id', '', false)")) {
            ps.setString(1, userId.toString());
            ps.execute();
        }
    }

    private UUID insertPlatformAdmin() {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO app_user (id, email, password_hash, display_name, status, platform_role, data_origin) "
                + "VALUES (?, ?, 'x', 'Admin', 'ACTIVE', 'PLATFORM_ADMIN', 'synthetic')", id,
                "admin-" + id.toString().substring(0, 8) + "@example.test");
        return id;
    }

    @Test
    void platformAdminModeOnlyOpensForActiveAdminsAndNeverReachesBusinessData() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        data.createProduct(a.tenantId(), "ADM-" + UUID.randomUUID().toString().substring(0, 6), "Producto ficticio");
        UUID tenantEvent = UUID.randomUUID();
        UUID platformEvent = UUID.randomUUID();
        insertAuditRow(tenantEvent, a.tenantId());
        insertAuditRow(platformEvent, null);
        UUID adminId = insertPlatformAdmin();
        UUID otherAdmin = insertPlatformAdmin();
        try (Connection c = DbConnections.app()) {
            // El flag con un usuario que no es admin no abre nada.
            bindPlatformAdmin(c, a.owner().id());
            assertThat(count(c, "SELECT count(*) FROM audit_log WHERE id IN (?, ?)", tenantEvent, platformEvent)).isZero();
            assertThat(count(c, "SELECT count(*) FROM account_invitation")).isZero();
            assertDenied(c, "UPDATE app_user SET status = 'DISABLED' WHERE id = '" + a.staff().id() + "'");

            bindPlatformAdmin(c, adminId);
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", a.tenantId())).isOne();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership WHERE tenant_id = ?", a.tenantId())).isEqualTo(2);
            assertThat(count(c, "SELECT count(*) FROM audit_log WHERE id IN (?, ?)", tenantEvent, platformEvent)).isEqualTo(2);
            for (String table : List.of("product", "offer", "customer_order", "conversation", "message", "store")) {
                assertThat(count(c, "SELECT count(*) FROM " + table)).as(table).isZero();
            }
            assertDenied(c, "INSERT INTO product (tenant_id, sku, name, price, data_origin) VALUES ('"
                    + a.tenantId() + "', 'ADM-X', 'X', 1, 'synthetic')");
            assertDenied(c, "UPDATE audit_log SET action = 'X' WHERE id = '" + tenantEvent + "'");

            assertThat(update(c, "UPDATE app_user SET status = 'DISABLED' WHERE id = ?", a.staff().id())).isOne();
            assertThat(update(c, "UPDATE app_user SET status = 'ACTIVE' WHERE id = ?", a.staff().id())).isOne();
            assertDenied(c, "UPDATE app_user SET status = 'DISABLED' WHERE id = '" + otherAdmin + "'");
            assertDenied(c, "UPDATE app_user SET status = 'DISABLED' WHERE id = '" + adminId + "'");
            assertDenied(c, "INSERT INTO app_user (email, password_hash, display_name, platform_role, data_origin) "
                    + "VALUES ('real-admin@example.test', 'x', 'X', 'PLATFORM_ADMIN', 'real')");
            assertDenied(c, "INSERT INTO audit_log (tenant_id, actor_user_id, actor_type, action, data_origin) VALUES ('"
                    + a.tenantId() + "', '" + otherAdmin + "', 'USER', 'QA', 'synthetic')");

            // Un admin desactivado pierde el modo.
            admin.update("UPDATE app_user SET status = 'DISABLED' WHERE id = ?", adminId);
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", a.tenantId())).isZero();
        }
    }

    @Test
    void invitationLinkModeOnlySeesAndUsesItsOwnInvitation() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID adminId = insertPlatformAdmin();
        String mine = "a".repeat(64);
        String other = "b".repeat(64);
        admin.update("DELETE FROM account_invitation WHERE token_hash IN (?, ?)", mine, other);
        admin.update("INSERT INTO account_invitation (id, user_id, tenant_id, token_hash, expires_at, created_by, "
                + "data_origin) VALUES (?, ?, ?, ?, now() + interval '1 day', ?, 'synthetic')",
                UUID.randomUUID(), a.owner().id(), a.tenantId(), mine, adminId);
        admin.update("INSERT INTO account_invitation (id, user_id, tenant_id, token_hash, expires_at, created_by, "
                + "data_origin) VALUES (?, ?, ?, ?, now() + interval '1 day', ?, 'synthetic')",
                UUID.randomUUID(), b.owner().id(), b.tenantId(), other, adminId);
        try (Connection c = DbConnections.app()) {
            execute(c, "SELECT set_config('app.invitation_token_hash', '" + mine + "', false)");
            assertThat(count(c, "SELECT count(*) FROM account_invitation")).isOne();
            assertThat(count(c, "SELECT count(*) FROM tenant")).as("solo la cuenta de la invitacion").isOne();
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", a.tenantId())).isOne();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership")).isZero();
            assertThat(update(c, "UPDATE account_invitation SET used_at = now() WHERE token_hash IN (?, ?)", mine, other))
                    .isOne();
            assertDenied(c, "UPDATE account_invitation SET token_hash = '" + other + "' WHERE token_hash = '" + mine + "'");
            assertDenied(c, "INSERT INTO account_invitation (id, user_id, tenant_id, token_hash, expires_at, created_by, "
                    + "data_origin) VALUES (gen_random_uuid(), '" + a.owner().id() + "', '" + a.tenantId() + "', '"
                    + "c".repeat(64) + "', now(), '" + adminId + "', 'synthetic')");
        }
        admin.update("DELETE FROM account_invitation WHERE token_hash IN (?, ?)", mine, other);
    }

    @Test
    void everyFunctionInPublicPinsSearchPathAndIsNotSecurityDefiner() {
        List<String> functions = admin.queryForList("""
                SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                 WHERE n.nspname = 'public'
                   AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')""", String.class);
        assertThat(functions).contains("app_current_tenant_id", "app_current_user_id", "set_updated_at", "forbid_update_delete");
        assertThat(admin.queryForList("""
                SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                 WHERE n.nspname = 'public' AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
                   AND (p.proconfig IS NULL OR NOT 'search_path=pg_catalog, public' = ANY (p.proconfig))""", String.class))
                .as("funciones sin SET search_path = pg_catalog, public").isEmpty();
        assertThat(admin.queryForList("""
                SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                 WHERE n.nspname = 'public' AND p.prosecdef""", String.class)).as("SECURITY DEFINER").isEmpty();
    }

    @Test
    void functionExecuteIsNotGrantedToPublicAndOnlyContextFunctionsToTheApp() {
        assertThat(admin.queryForList("""
                SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                 WHERE n.nspname = 'public' AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
                   AND has_function_privilege('kitlisto_app', p.oid, 'EXECUTE')
                 ORDER BY p.proname""", String.class))
                .containsExactly("app_current_tenant_id", "app_current_user_id",
                        "app_inquiry_lookup_email", "app_inquiry_token_hash", "app_invitation_token_hash",
                        "app_is_maintenance", "app_is_marketplace", "app_is_platform_admin", "app_is_readable_institution", "app_order_lookup_code",
                        "app_order_token_hash");
        assertThat(admin.queryForList("""
                SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                 WHERE n.nspname = 'public' AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
                   AND EXISTS (SELECT 1 FROM aclexplode(coalesce(p.proacl, acldefault('f', p.proowner))) x
                                WHERE x.grantee = 0 AND x.privilege_type = 'EXECUTE')""", String.class))
                .as("EXECUTE concedido a PUBLIC").isEmpty();
    }

    @Test
    void auditLogRequiresValidActorTypeWithoutDefault() {
        assertThat(admin.queryForObject("""
                SELECT is_nullable || '/' || coalesce(column_default, 'sin-default') FROM information_schema.columns
                 WHERE table_name = 'audit_log' AND column_name = 'actor_type'""", String.class)).isEqualTo("NO/sin-default");
        for (String type : List.of("USER", "GUEST", "SYSTEM")) {
            UUID id = UUID.randomUUID();
            assertThat(admin.update("INSERT INTO audit_log (id, tenant_id, actor_type, action, data_origin) "
                    + "VALUES (?, NULL, ?, 'QA_FIXTURE', 'synthetic')", id, type)).isEqualTo(1);
        }
        assertThatThrownBy(() -> admin.update("INSERT INTO audit_log (tenant_id, actor_type, action, data_origin) "
                + "VALUES (NULL, 'ROBOT', 'QA_FIXTURE', 'synthetic')")).hasMessageContaining("audit_log_actor_type_chk");
        assertThatThrownBy(() -> admin.update("INSERT INTO audit_log (tenant_id, action, data_origin) "
                + "VALUES (NULL, 'QA_FIXTURE', 'synthetic')")).hasMessageContaining("actor_type");
    }

    @Test
    void tenantTransactionCannotInsertPlatformAuditRowsButNoTenantContextCan() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        String sql = "INSERT INTO audit_log (tenant_id, actor_type, action, outcome, data_origin) "
                + "VALUES (NULL, 'SYSTEM', 'QA_PLATFORM', 'SUCCESS', 'synthetic')";
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, a.tenantId(), a.owner().id());
            assertDenied(c, sql);
        }
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, null, a.owner().id()); // usuario sin tenant activo
            assertThat(update(c, sql)).as("evento de plataforma sin tenant activo").isEqualTo(1);
            assertDenied(c, "INSERT INTO audit_log (tenant_id, actor_type, action, outcome, data_origin) VALUES ('"
                    + a.tenantId() + "', 'SYSTEM', 'X', 'SUCCESS', 'synthetic')");
        }
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'QA_PLATFORM' AND tenant_id IS NULL",
                Integer.class)).isGreaterThanOrEqualTo(1);
    }
}
