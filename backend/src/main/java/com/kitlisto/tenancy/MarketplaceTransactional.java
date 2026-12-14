package com.kitlisto.tenancy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Lectura publica del portal (sin login): abre una transaccion de SOLO LECTURA nueva, fija {@code app.marketplace = on}
 * y deja vacios {@code app.tenant_id} y {@code app.user_id}, aunque haya una sesion iniciada. RLS solo deja ver
 * datos publicados de tenants verificados (V10). No se une a una transaccion existente (IllegalStateException).
 * Uso restringido al modulo marketplace (regla ArchUnit).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface MarketplaceTransactional {
}
