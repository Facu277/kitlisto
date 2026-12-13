package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;

/**
 * Limite transaccional de los casos de uso de tenant: exige TenantContext, abre la transaccion (REQUIRED) y fija las
 * variables RLS como primera sentencia de la conexion, y luego ejecuta el metodo. Excepciones: rollback y se relanzan
 * intactas. Si se une a una transaccion existente verifica que no este fijada a otro tenant/usuario.
 */
final class TenantTransactionInterceptor implements MethodInterceptor {

    private final ObjectProvider<? extends PlatformTransactionManager> transactionManager;
    private final ObjectProvider<RlsSession> rlsSession;

    TenantTransactionInterceptor(ObjectProvider<? extends PlatformTransactionManager> transactionManager,
                                 ObjectProvider<RlsSession> rlsSession) {
        this.transactionManager = transactionManager;
        this.rlsSession = rlsSession;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        TenantContext context = TenantContextHolder.require(); // IllegalStateException antes de la base
        boolean joining = TransactionSynchronizationManager.isActualTransactionActive();
        TransactionTemplate template = new TransactionTemplate(transactionManager.getObject());
        template.setReadOnly(isReadOnly(invocation));
        RlsSession rls = rlsSession.getObject();
        try {
            return template.execute(status -> {
                if (joining) {
                    rls.bindOrVerifyTenant(context.tenantId(), context.userId());
                } else {
                    rls.bindTenant(context.tenantId(), context.userId());
                }
                try {
                    return invocation.proceed();
                } catch (Throwable ex) {
                    throw new WrappedThrowable(ex); // fuerza rollback; se desenvuelve abajo
                }
            });
        } catch (WrappedThrowable wrapped) {
            throw wrapped.getCause();
        }
    }

    private static boolean isReadOnly(MethodInvocation invocation) {
        Class<?> target = invocation.getThis() == null ? invocation.getMethod().getDeclaringClass()
                : AopUtils.getTargetClass(invocation.getThis());
        Method method = AopUtils.getMostSpecificMethod(invocation.getMethod(), target);
        TenantTransactional onMethod = AnnotatedElementUtils.findMergedAnnotation(method, TenantTransactional.class);
        if (onMethod != null) {
            return onMethod.readOnly();
        }
        TenantTransactional onClass = AnnotatedElementUtils.findMergedAnnotation(target, TenantTransactional.class);
        return onClass != null && onClass.readOnly();
    }

    private static final class WrappedThrowable extends RuntimeException {
        WrappedThrowable(Throwable cause) {
            super(cause);
        }
    }
}
