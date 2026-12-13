package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.FileStorage;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Almacenamiento temporal en memoria. Sin buckets externos. La clave la genera el servidor
 * (nunca se usa el nombre de archivo del cliente), lo que evita path traversal.
 *
 * <p>Valida el contenido real y no solo el tipo declarado (firmas PNG/JPEG/WEBP, UTF-8 válido en CSV) y limita
 * la memoria total. No conoce tenants: ver el contrato de seguridad en {@link FileStorage}.
 */
public class FakeFileStorage implements FileStorage, FakeProvider {

    static final Set<String> ALLOWED_CONTENT_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "text/csv");

    /** Tope de memoria total del almacenamiento simulado; al superarse se rechaza el archivo nuevo. */
    static final long MAX_TOTAL_BYTES = 100L * 1024 * 1024;

    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private final AtomicLong usedBytes = new AtomicLong();

    @Override
    public StoredFile store(String contentType, byte[] content) {
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("Tipo de archivo no permitido");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("El archivo está vacío");
        }
        if (content.length > MAX_SIZE_BYTES) {
            throw new IllegalArgumentException("El archivo supera el máximo de " + MAX_SIZE_BYTES + " bytes");
        }
        if (!matchesDeclaredType(contentType, content)) {
            throw new IllegalArgumentException("El contenido del archivo no coincide con el tipo declarado");
        }
        if (usedBytes.addAndGet(content.length) > MAX_TOTAL_BYTES) {
            usedBytes.addAndGet(-content.length);
            throw new IllegalStateException("Almacenamiento simulado lleno");
        }
        String key = UUID.randomUUID().toString();
        files.put(key, content.clone());
        return new StoredFile(key, contentType, content.length);
    }

    @Override
    public Optional<byte[]> read(String key) {
        if (key == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(files.get(key)).map(byte[]::clone);
    }

    @Override
    public void delete(String key) {
        if (key == null) {
            return;
        }
        byte[] removed = files.remove(key);
        if (removed != null) {
            usedBytes.addAndGet(-removed.length);
        }
    }

    private static boolean matchesDeclaredType(String contentType, byte[] c) {
        return switch (contentType) {
            case "image/png" -> startsWith(c, 0x89, 0x50, 0x4E, 0x47);
            case "image/jpeg" -> startsWith(c, 0xFF, 0xD8, 0xFF);
            case "image/webp" -> c.length >= 12
                    && startsWith(c, 'R', 'I', 'F', 'F')
                    && c[8] == 'W' && c[9] == 'E' && c[10] == 'B' && c[11] == 'P';
            case "text/csv" -> isValidUtf8(c);
            default -> false;
        };
    }

    private static boolean startsWith(byte[] content, int... signature) {
        if (content.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((content[i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidUtf8(byte[] content) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content));
            return true;
        } catch (CharacterCodingException invalid) {
            return false;
        }
    }

    /** Bytes actualmente guardados (para pruebas y diagnóstico). */
    long usedBytes() {
        return usedBytes.get();
    }
}
