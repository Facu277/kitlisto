package com.kitlisto.testsupport;

import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/** Apunta un @SpringBootTest al PostgreSQL compartido (app como kitlisto_app, Flyway como kitlisto_migrator). */
public class PostgresContextInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        TestPropertyValues.of(
                "spring.datasource.url=" + PostgresTestSupport.jdbcUrl(),
                "spring.datasource.username=" + PostgresTestSupport.APP_USER,
                "spring.datasource.password=" + PostgresTestSupport.APP_PASSWORD,
                "spring.flyway.user=" + PostgresTestSupport.MIGRATOR_USER,
                "spring.flyway.password=" + PostgresTestSupport.MIGRATOR_PASSWORD
        ).applyTo(context);
    }
}
