package com.kitlisto.providers;

import java.util.Optional;

/**
 * Puerto de almacenamiento de archivos (imágenes de productos, CSV de importación).
 *
 * <p><b>Contrato de seguridad:</b> este puerto solo guarda blobs identificados por una clave opaca generada por
 * el servidor. No conoce tenants ni usuarios: el módulo dueño del archivo debe verificar la pertenencia
 * (tenant) contra su propia fila antes de llamar a {@link #read(String)} o {@link #delete(String)}, y estas
 * operaciones nunca se exponen directamente por la API (una clave adivinada o filtrada no debe dar acceso).
 * {@link #store(String, byte[])} valida el contenido real (firma binaria / UTF-8 en CSV), no solo el tipo declarado.
 */
public interface FileStorage {

    long MAX_SIZE_BYTES = 5L * 1024 * 1024;

    StoredFile store(String contentType, byte[] content);

    Optional<byte[]> read(String key);

    void delete(String key);

    record StoredFile(String key, String contentType, long sizeBytes) {
    }
}
