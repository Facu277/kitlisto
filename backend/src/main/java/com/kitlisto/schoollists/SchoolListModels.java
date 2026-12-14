package com.kitlisto.schoollists;

import com.kitlisto.academics.EducationLevel;
import com.kitlisto.shared.SupplyCategory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Modelos de lectura y escritura del modulo (records inmutables). */
public final class SchoolListModels {

    private SchoolListModels() {
    }

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";
    public static final String DRAFT = "DRAFT";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String SUPERSEDED = "SUPERSEDED";

    /** Maximo de articulos por version. */
    public static final int MAX_ITEMS = 200;

    /** Articulo requerido (independiente de marca). {@code position} empieza en 1. */
    public record ListItem(int position, SupplyCategory category, String description, int quantity, boolean mandatory,
                           String notes) {

        @Override
        public String toString() {
            return "ListItem[position=" + position + ", category=" + category + "]";
        }
    }

    /** Articulo a guardar en un borrador (la posicion la da el orden de la lista). */
    public record NewItem(SupplyCategory category, String description, int quantity, boolean mandatory, String notes) {

        @Override
        public String toString() {
            return "NewItem[category=" + category + "]";
        }
    }

    /** Version con su contenido. {@code revision} cambia con cada guardado del borrador (control de concurrencia). */
    public record ListVersion(UUID id, int number, String status, int revision, Instant publishedAt, List<ListItem> items) {
    }

    /** Entrada del historial de versiones. */
    public record VersionInfo(UUID id, int number, String status, Instant publishedAt) {
    }

    /** Lista de la institucion con referencias resueltas. */
    public record SchoolListSummary(UUID id, UUID academicYearId, int year, UUID gradeId, EducationLevel level,
                                    String gradeName, String division, String status, Integer publishedVersion,
                                    Integer draftVersion, Instant updatedAt) {
    }

    /** Detalle para la institucion: borrador, version vigente e historial. */
    public record SchoolListDetail(SchoolListSummary list, ListVersion draft, ListVersion published,
                                   List<VersionInfo> versions) {
    }

    /** Version vigente de una lista, vista desde una libreria. */
    public record PublishedListSummary(UUID versionId, UUID listId, String institutionName, String institutionSlug,
                                       int year, EducationLevel level, String gradeName, String division,
                                       int versionNumber, Instant publishedAt, int itemCount) {
    }

    /** Detalle de una version publicada; {@code current} es false si fue reemplazada por otra mas nueva. */
    public record PublishedListDetail(PublishedListSummary list, boolean current, List<ListItem> items) {
    }
}
