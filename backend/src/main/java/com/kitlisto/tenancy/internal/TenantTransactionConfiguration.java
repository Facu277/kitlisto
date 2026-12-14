package com.kitlisto.tenancy.internal;

import com.kitlisto.tenancy.MarketplaceTransactional;
import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.ComposablePointcut;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Registra el advisor de {@link TenantTransactional} (Spring AOP, sin AspectJ). El unico gestor transaccional de la
 * aplicacion es el {@link DataSourceTransactionManager} de Spring Boot (sin JPA no hay ambiguedad).
 */
@Configuration(proxyBeanMethods = false)
class TenantTransactionConfiguration {

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor tenantTransactionAdvisor(ObjectProvider<DataSourceTransactionManager> transactionManager,
                                            ObjectProvider<RlsSession> rlsSession) {
        ComposablePointcut pointcut = new ComposablePointcut(
                AnnotationMatchingPointcut.forMethodAnnotation(TenantTransactional.class))
                .union(new AnnotationMatchingPointcut(TenantTransactional.class, true));
        return new DefaultPointcutAdvisor(pointcut, new TenantTransactionInterceptor(transactionManager, rlsSession));
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor marketplaceTransactionAdvisor(ObjectProvider<DataSourceTransactionManager> transactionManager,
                                                 ObjectProvider<RlsSession> rlsSession) {
        ComposablePointcut pointcut = new ComposablePointcut(
                AnnotationMatchingPointcut.forMethodAnnotation(MarketplaceTransactional.class))
                .union(new AnnotationMatchingPointcut(MarketplaceTransactional.class, true));
        return new DefaultPointcutAdvisor(pointcut, new MarketplaceTransactionInterceptor(transactionManager, rlsSession));
    }
}
