package com.kitlisto.academics;

import java.time.Instant;
import java.util.UUID;

/** Sala o grado configurable de una institucion ("Sala de 4", "1.er grado"). {@code sortOrder} ordena la vista. */
public record Grade(UUID id, EducationLevel level, String name, int sortOrder, Instant createdAt, Instant updatedAt) {
}
