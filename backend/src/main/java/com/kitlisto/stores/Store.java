package com.kitlisto.stores;

import java.time.Instant;
import java.util.UUID;

/** Sucursal de una libreria. */
public record Store(UUID id, String name, String addressLine, String city, Province province, String pickupNotes,
                    String status, Instant createdAt, Instant updatedAt) {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";

    /** Datos de una sucursal nueva. */
    public record Draft(String name, String addressLine, String city, Province province, String pickupNotes) {

        @Override
        public String toString() {
            return "Store.Draft[***]";
        }
    }

    /** Cambio parcial: null no modifica; notas vacias se borran. */
    public record Changes(String name, String addressLine, String city, Province province, String pickupNotes) {

        @Override
        public String toString() {
            return "Store.Changes[***]";
        }
    }
}
