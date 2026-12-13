package com.kitlisto;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Punto de entrada del monolito modular KitListo.
 * Cada subpaquete directo de {@code com.kitlisto} es un módulo verificado por Spring Modulith.
 */
@SpringBootApplication
public class KitListoApplication {

    public static void main(String[] args) {
        SpringApplication.run(KitListoApplication.class, args);
    }
}
