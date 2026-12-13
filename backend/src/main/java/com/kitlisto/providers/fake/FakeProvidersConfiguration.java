package com.kitlisto.providers.fake;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Registra las únicas implementaciones de proveedores que existen en el MVP: las fake.
 * No hay adaptadores reales en el código; si en el futuro se agregan, deben quedar fuera
 * de local/test/demo (lo verifica {@code ProviderSafetyGuard}).
 */
@Configuration(proxyBeanMethods = false)
public class FakeProvidersConfiguration {

    @Bean
    FakePaymentProvider paymentProvider(Clock clock) {
        return new FakePaymentProvider(clock);
    }

    @Bean
    FakeEmailSender emailSender(Clock clock) {
        return new FakeEmailSender(clock);
    }

    @Bean
    FakeWhatsAppLinkGenerator whatsAppLinkGenerator() {
        return new FakeWhatsAppLinkGenerator();
    }

    @Bean
    FakeFileStorage fileStorage() {
        return new FakeFileStorage();
    }

    @Bean
    FakeSubscriptionProvider subscriptionProvider(Clock clock) {
        return new FakeSubscriptionProvider(clock);
    }
}
