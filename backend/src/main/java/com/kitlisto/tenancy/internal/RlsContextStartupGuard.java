package com.kitlisto.tenancy.internal;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Arranque seguro (fail fast): una conexion recien abierta NO puede traer contexto RLS. Si el rol o la base tuvieran
 * {@code ALTER ROLE ... SET app.tenant_id} (pg_db_role_setting) o la conexion llegara con valores heredados, todas
 * las politicas dependerian de un tenant fantasma. En ese caso la aplicacion no arranca.
 */
@Component
class RlsContextStartupGuard implements SmartInitializingSingleton {

    private final JdbcClient jdbc;

    RlsContextStartupGuard(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void afterSingletonsInstantiated() {
        String[] settings = jdbc.sql("SELECT coalesce(current_setting('app.tenant_id', true), ''), "
                        + "coalesce(current_setting('app.user_id', true), '')")
                .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2)}).single();
        if (!settings[0].isEmpty() || !settings[1].isEmpty()) {
            throw new IllegalStateException("Una conexion nueva trae app.tenant_id/app.user_id preconfigurados: "
                    + "el contexto RLS debe estar vacio hasta que el backend lo fije por transaccion");
        }
        Long presetsInCatalog = jdbc.sql("""
                        SELECT count(*) FROM pg_db_role_setting s
                         WHERE EXISTS (SELECT 1 FROM unnest(s.setconfig) c WHERE c LIKE 'app.%')""")
                .query(Long.class).single();
        if (presetsInCatalog != null && presetsInCatalog > 0) {
            throw new IllegalStateException("pg_db_role_setting define variables app.* (ALTER ROLE/DATABASE ... SET): "
                    + "eliminarlas, el contexto RLS lo fija solo el backend por transaccion");
        }
    }
}
