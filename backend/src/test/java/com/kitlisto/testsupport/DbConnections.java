package com.kitlisto.testsupport;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Conexiones JDBC directas (sin pool de la aplicacion) con los roles reales: {@code kitlisto_app} (runtime, sujeto a
 * RLS) y {@code kitlisto_migrator} (duenio de los objetos, usado por Flyway). Solo para pruebas de base de datos.
 */
public final class DbConnections {

    private DbConnections() {
    }

    public static Connection app() throws SQLException {
        return DriverManager.getConnection(PostgresTestSupport.jdbcUrl(), PostgresTestSupport.APP_USER,
                PostgresTestSupport.APP_PASSWORD);
    }

    public static Connection migrator() throws SQLException {
        return DriverManager.getConnection(PostgresTestSupport.jdbcUrl(), PostgresTestSupport.MIGRATOR_USER,
                PostgresTestSupport.MIGRATOR_PASSWORD);
    }

    /**
     * Fija el contexto RLS a nivel de SESION de esta conexion de prueba (set_config(..., false)). La aplicacion NUNCA
     * lo hace asi (usa true = local a la transaccion); aca sirve para encadenar sentencias con autocommit sin que un
     * error aborte una transaccion.
     */
    public static void bindSession(Connection c, UUID tenantId, UUID userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.tenant_id', ?, false), "
                + "set_config('app.user_id', ?, false)")) {
            ps.setString(1, tenantId == null ? "" : tenantId.toString());
            ps.setString(2, userId == null ? "" : userId.toString());
            ps.execute();
        }
    }

    public static long count(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Ejecuta DML/DDL y devuelve las filas afectadas. */
    public static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        }
    }

    /** Ejecuta una sentencia cualquiera (por ejemplo TRUNCATE o DDL). */
    public static void execute(Connection c, String sql) throws SQLException {
        try (java.sql.Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static void bind(PreparedStatement ps, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
    }
}
