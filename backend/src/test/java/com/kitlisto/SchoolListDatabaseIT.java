package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.DbConnections;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

import static com.kitlisto.testsupport.DbConnections.count;
import static com.kitlisto.testsupport.DbConnections.execute;
import static com.kitlisto.testsupport.DbConnections.update;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Garantias de la migracion V5 verificadas con los roles reales: inmutabilidad de versiones publicadas, coherencia
 * entre tipo de tenant y rol/tabla, y que RLS no deje ver borradores ni datos de instituciones no verificadas.
 */
class SchoolListDatabaseIT extends AbstractApiIT {

    private record Fixture(TestData.Institution institution, UUID yearId, UUID gradeId, UUID listId, UUID versionId) {
    }

    private Fixture institution(String status, boolean publish) {
        TestData.Institution institution = data.createInstitution(status);
        UUID year = data.createAcademicYear(institution.tenantId(), 2027);
        UUID grade = data.createGrade(institution.tenantId(), "INICIAL", "Sala de 3");
        UUID[] list = data.createList(institution.tenantId(), year, grade, null, publish);
        return new Fixture(institution, year, grade, list[0], list[1]);
    }

    private static void assertRejected(Connection c, String sql, Object... params) {
        assertThatThrownBy(() -> update(c, sql, params)).as(sql).isInstanceOf(SQLException.class);
    }

    @Test
    void publishedVersionsAndTheirItemsAreImmutableEvenForTheOwner() throws Exception {
        Fixture f = institution("VERIFIED", true);
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, f.institution().tenantId(), f.institution().admin().id());
            assertRejected(c, "UPDATE school_list_version SET revision = revision + 1 WHERE id = ?", f.versionId());
            assertRejected(c, "UPDATE school_list_version SET status = 'DRAFT', published_at = NULL WHERE id = ?", f.versionId());
            assertRejected(c, "UPDATE school_list_item SET quantity = 9 WHERE version_id = ?", f.versionId());
            assertRejected(c, "DELETE FROM school_list_item WHERE version_id = ?", f.versionId());
            assertRejected(c, "INSERT INTO school_list_item (tenant_id, version_id, position, category, description, "
                    + "quantity, mandatory, data_origin) VALUES (?, ?, 2, 'OTROS', 'X', 1, true, 'synthetic')",
                    f.institution().tenantId(), f.versionId());
            assertRejected(c, "DELETE FROM school_list_version WHERE id = ?", f.versionId());

            assertThat(update(c, "UPDATE school_list_version SET status = 'SUPERSEDED' WHERE id = ?", f.versionId()))
                    .as("la unica transicion permitida").isEqualTo(1);
            assertRejected(c, "UPDATE school_list_version SET status = 'PUBLISHED' WHERE id = ?", f.versionId());
        }
        assertThat(admin.queryForObject("SELECT quantity FROM school_list_item WHERE version_id = ?", Integer.class,
                f.versionId())).isEqualTo(2);
    }

    @Test
    void aDraftCannotJumpToSuperseded() throws Exception {
        Fixture f = institution("VERIFIED", false);
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, f.institution().tenantId(), f.institution().admin().id());
            assertRejected(c, "UPDATE school_list_version SET status = 'SUPERSEDED' WHERE id = ?", f.versionId());
            assertRejected(c, "UPDATE school_list_version SET status = 'PUBLISHED' WHERE id = ?", f.versionId());
        }
    }

    @Test
    void tenantKindIsImmutableAndRolesTablesMustMatchIt() {
        Fixture f = institution("VERIFIED", false);
        TestData.Bookstore store = data.createBookstore();

        assertThatThrownBy(() -> admin.update("UPDATE tenant SET kind = 'BOOKSTORE' WHERE id = ?", f.institution().tenantId()))
                .as("el tipo de tenant no cambia");
        assertThatThrownBy(() -> admin.update("INSERT INTO tenant_membership (id, tenant_id, tenant_kind, user_id, role, "
                + "data_origin) VALUES (?, ?, 'INSTITUTION', ?, 'BOOKSTORE_OWNER', 'synthetic')", UUID.randomUUID(),
                f.institution().tenantId(), data.createUser("x-" + UUID.randomUUID() + "@example.test", "ACTIVE").id()))
                .as("rol de libreria en una institucion");
        assertThatThrownBy(() -> admin.update("INSERT INTO tenant_membership (id, tenant_id, tenant_kind, user_id, role, "
                + "data_origin) VALUES (?, ?, 'INSTITUTION', ?, 'INSTITUTION_ADMIN', 'synthetic')", UUID.randomUUID(),
                store.tenantId(), data.createUser("y-" + UUID.randomUUID() + "@example.test", "ACTIVE").id()))
                .as("declarar INSTITUTION sobre una libreria rompe la FK compuesta");
        assertThatThrownBy(() -> admin.update("INSERT INTO product (tenant_id, sku, name, price, data_origin) "
                + "VALUES (?, 'X', 'X', 1, 'synthetic')", f.institution().tenantId()))
                .as("una institucion no tiene catalogo");
        assertThatThrownBy(() -> data.createAcademicYear(store.tenantId(), 2027))
                .as("una libreria no tiene ciclos lectivos");
    }

    @Test
    void rlsHidesDraftsAndUnverifiedInstitutionsFromOtherTenants() throws Exception {
        Fixture published = institution("VERIFIED", true);
        Fixture draft = institution("VERIFIED", false);
        Fixture pending = institution("PENDING", true);
        TestData.Bookstore store = data.createBookstore();

        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, store.tenantId(), store.staff().id());
            assertThat(count(c, "SELECT count(*) FROM school_list_version WHERE id = ?", published.versionId())).isEqualTo(1);
            assertThat(count(c, "SELECT count(*) FROM school_list_item WHERE version_id = ?", published.versionId())).isEqualTo(1);
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", published.institution().tenantId())).isEqualTo(1);

            assertThat(count(c, "SELECT count(*) FROM school_list_version WHERE id = ?", draft.versionId())).isZero();
            assertThat(count(c, "SELECT count(*) FROM school_list_item WHERE version_id = ?", draft.versionId())).isZero();
            assertThat(count(c, "SELECT count(*) FROM school_list_version WHERE id = ?", pending.versionId())).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant WHERE id = ?", pending.institution().tenantId())).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership WHERE tenant_id = ?",
                    published.institution().tenantId())).as("las membresias nunca son publicas").isZero();

            assertThat(update(c, "UPDATE school_list SET status = 'ARCHIVED' WHERE id = ?", published.listId()))
                    .as("leer no habilita escribir").isZero();
            assertThatThrownBy(() -> execute(c, "INSERT INTO school_list_item (tenant_id, version_id, position, category, "
                    + "description, quantity, mandatory, data_origin) VALUES ('" + draft.institution().tenantId() + "', '"
                    + draft.versionId() + "', 9, 'OTROS', 'X', 1, true, 'synthetic')"))
                    .isInstanceOf(SQLException.class);
        }
        try (Connection c = DbConnections.app()) {
            DbConnections.bindSession(c, store.tenantId(), null);
            assertThat(count(c, "SELECT count(*) FROM school_list_version WHERE id = ?", published.versionId()))
                    .as("sin usuario no hay lectura publica").isZero();
        }
        assertThat(admin.queryForObject("SELECT status FROM school_list WHERE id = ?", String.class, published.listId()))
                .isEqualTo("ACTIVE");
        assertThat(admin.queryForObject("SELECT count(*) FROM school_list_item WHERE version_id = ?", Integer.class,
                draft.versionId())).isEqualTo(1);
    }
}
