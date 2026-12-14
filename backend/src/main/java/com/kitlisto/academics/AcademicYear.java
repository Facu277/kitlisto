package com.kitlisto.academics;

import java.time.Instant;
import java.util.UUID;

/** Ciclo lectivo de una institucion (p. ej. 2027). */
public record AcademicYear(UUID id, int year, Instant createdAt) {
}
