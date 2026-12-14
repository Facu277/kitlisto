package com.kitlisto.orders;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Programa el mantenimiento de pedidos cada 5 minutos (un solo nodo en el MVP; las filas se bloquean igual). Se
 * desactiva con {@code kitlisto.orders.maintenance.enabled=false} (pruebas: se invoca a mano con reloj fijo).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "kitlisto.orders.maintenance.enabled", havingValue = "true", matchIfMissing = true)
class OrderScheduling {

    private static final Logger log = LoggerFactory.getLogger(OrderScheduling.class);

    private final OrderMaintenance maintenance;

    OrderScheduling(OrderMaintenance maintenance) {
        this.maintenance = maintenance;
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${kitlisto.orders.maintenance.interval:PT5M}")
    void tick() {
        try {
            maintenance.run();
        } catch (RuntimeException e) {
            log.error("Fallo el mantenimiento de pedidos ({})", e.getClass().getSimpleName());
        }
    }
}
