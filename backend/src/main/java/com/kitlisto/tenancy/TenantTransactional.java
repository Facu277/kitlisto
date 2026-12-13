package com.kitlisto.tenancy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marca un caso de uso de tenant (lecturas incluidas). Abre una transaccion y fija las variables de sesion RLS
 * ({@code app.tenant_id}, {@code app.user_id}) como primera sentencia. Requiere {@link TenantContext}; si falta lanza
 * IllegalStateException antes de acceder a la base. Usar en lugar de {@code @Transactional} en servicios de tenant.
 * Los servicios deben ser clases no finales con metodos publicos (proxy CGLIB).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface TenantTransactional {

    boolean readOnly() default false;
}
