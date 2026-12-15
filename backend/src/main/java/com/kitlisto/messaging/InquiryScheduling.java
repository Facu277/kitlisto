package com.kitlisto.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Programa el mantenimiento de consultas cada hora. Se desactiva con {@code kitlisto.messaging.maintenance.enabled=false}
 * (pruebas: se invoca a mano con reloj controlado).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "kitlisto.messaging.maintenance.enabled", havingValue = "true", matchIfMissing = true)
class InquiryScheduling {

    private static final Logger log = LoggerFactory.getLogger(InquiryScheduling.class);

    private final InquiryMaintenance maintenance;

    InquiryScheduling(InquiryMaintenance maintenance) {
        this.maintenance = maintenance;
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "${kitlisto.messaging.maintenance.interval:PT1H}")
    void tick() {
        try {
            maintenance.run();
        } catch (RuntimeException e) {
            log.error("Fallo el mantenimiento de consultas ({})", e.getClass().getSimpleName());
        }
    }
}
