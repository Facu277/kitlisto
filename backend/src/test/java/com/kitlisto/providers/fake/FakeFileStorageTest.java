package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.FileStorage;
import com.kitlisto.providers.FileStorage.StoredFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeFileStorageTest {

    /** Contenidos minimos con la firma valida de cada tipo permitido. */
    static final Map<String, byte[]> VALID_CONTENT = Map.of(
            "image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A},
            "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0},
            "image/webp", new byte[]{'R', 'I', 'F', 'F', 0x10, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '},
            "text/csv", "nombre,precio\nCuaderno,1500.00\nLápiz ñandú,300.50\n".getBytes(StandardCharsets.UTF_8));

    static byte[] valid(String contentType) {
        return VALID_CONTENT.get(contentType).clone();
    }

    /** Contenido valido para el tipo, rellenado con ceros hasta el largo pedido. */
    static byte[] validOfSize(String contentType, int size) {
        byte[] header = VALID_CONTENT.get(contentType);
        byte[] content = new byte[size];
        System.arraycopy(header, 0, content, 0, Math.min(header.length, size));
        if (contentType.equals("text/csv")) {
            java.util.Arrays.fill(content, header.length, size, (byte) 'a');
        }
        return content;
    }

    private final FakeFileStorage storage = new FakeFileStorage();

    @Test
    void isAFakeProvider() {
        assertThat(storage).isInstanceOf(FakeProvider.class).isInstanceOf(FileStorage.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/png", "image/jpeg", "image/webp", "text/csv"})
    void allowedContentTypesAreStoredWithServerGeneratedUuidKey(String contentType) {
        byte[] content = valid(contentType);

        StoredFile stored = storage.store(contentType, content);

        assertThat(UUID.fromString(stored.key())).isNotNull();
        assertThat(stored.contentType()).isEqualTo(contentType);
        assertThat(stored.sizeBytes()).isEqualTo(content.length);
        assertThat(storage.read(stored.key())).contains(content);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/pdf", "image/svg+xml", "image/gif", "text/html", "application/x-sh",
            "application/octet-stream", "IMAGE/PNG", ""})
    void otherContentTypesAreRejected(String contentType) {
        assertThatThrownBy(() -> storage.store(contentType, new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectionMessageDoesNotEchoTheDeclaredContentType() {
        assertThatThrownBy(() -> storage.store("application/x-secreto-42", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("x-secreto-42");
    }

    @Test
    void nullContentTypeIsRejected() {
        assertThatThrownBy(() -> storage.store(null, new byte[]{1})).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void emptyAndNullContentAreRejected() {
        assertThatThrownBy(() -> storage.store("image/png", new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("image/png", null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sizeLimitIs5MbInclusive() {
        StoredFile exactlyMax = storage.store("image/png", validOfSize("image/png", (int) FileStorage.MAX_SIZE_BYTES));
        assertThat(exactlyMax.sizeBytes()).isEqualTo(5L * 1024 * 1024);

        assertThatThrownBy(() -> storage.store("image/png",
                validOfSize("image/png", (int) FileStorage.MAX_SIZE_BYTES + 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void eachStoreGeneratesADifferentKey() {
        StoredFile a = storage.store("text/csv", valid("text/csv"));
        StoredFile b = storage.store("text/csv", valid("text/csv"));

        assertThat(a.key()).isNotEqualTo(b.key());
    }

    @Test
    void storedContentIsIsolatedFromTheCallersArray() {
        byte[] original = valid("image/png");
        byte[] snapshot = original.clone();
        StoredFile stored = storage.store("image/png", original);

        original[4] = 99;

        assertThat(storage.read(stored.key()).orElseThrow()).containsExactly(snapshot);
    }

    @Test
    void readReturnsADefensiveCopy() {
        byte[] content = valid("image/png");
        StoredFile stored = storage.store("image/png", content);

        byte[] firstRead = storage.read(stored.key()).orElseThrow();
        firstRead[4] = 77;

        assertThat(storage.read(stored.key()).orElseThrow()).containsExactly(content);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../etc/passwd", "..\\windows\\system32", "no-existe", ""})
    void unknownOrTraversalKeysReadNothing(String key) {
        assertThat(storage.read(key)).isEmpty();
    }

    @Test
    void nullKeysAreHarmless() {
        assertThat(storage.read(null)).isEmpty();
        storage.delete(null);
    }

    @Test
    void deleteRemovesTheFileAndIsIdempotent() {
        StoredFile stored = storage.store("image/webp", valid("image/webp"));

        storage.delete(stored.key());
        storage.delete(stored.key());

        assertThat(storage.read(stored.key())).isEmpty();
    }

    // --- Validacion del contenido real (magic bytes / UTF-8) ---

    @ParameterizedTest
    @ValueSource(strings = {"image/png", "image/jpeg", "image/webp"})
    void imagesWithTheWrongSignatureAreRejected(String contentType) {
        byte[] htmlDisguisedAsImage = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> storage.store(contentType, htmlDisguisedAsImage))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aValidSignatureOfAnotherImageTypeIsRejected() {
        assertThatThrownBy(() -> storage.store("image/png", valid("image/jpeg")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("image/jpeg", valid("image/png")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("image/webp", valid("image/png")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void truncatedSignaturesAreRejected() {
        assertThatThrownBy(() -> storage.store("image/png", new byte[]{(byte) 0x89, 0x50, 0x4E}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("image/webp",
                new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B'}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void webpNeedsBothRiffAndWebpMarkers() {
        byte[] riffWave = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E'};
        byte[] noRiff = {'X', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};

        assertThatThrownBy(() -> storage.store("image/webp", riffWave)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("image/webp", noRiff)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void csvMustBeValidUtf8() {
        byte[] latin1 = "nombre,precio\nÑandú,10\n".getBytes(StandardCharsets.ISO_8859_1);
        byte[] truncatedMultibyte = {'a', ',', 'b', '\n', (byte) 0xC3};
        byte[] overlong = {(byte) 0xC0, (byte) 0xAF};

        assertThatThrownBy(() -> storage.store("text/csv", latin1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("text/csv", truncatedMultibyte)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("text/csv", overlong)).isInstanceOf(IllegalArgumentException.class);
        assertThat(storage.store("text/csv", "nombre,precio\nÑandú,10\n".getBytes(StandardCharsets.UTF_8)).key())
                .isNotBlank();
    }

    @Test
    void mismatchMessageDoesNotEchoContentOrType() {
        assertThatThrownBy(() -> storage.store("image/png", "contenido-secreto-42".getBytes(StandardCharsets.UTF_8)))
                .hasMessageNotContaining("secreto-42");
    }

    // --- Tope total de memoria ---

    @Test
    void totalMemoryIsCappedAndDeleteFreesSpace() {
        int fileSize = (int) FileStorage.MAX_SIZE_BYTES;
        int filesThatFit = (int) (FakeFileStorage.MAX_TOTAL_BYTES / fileSize);
        StoredFile first = null;
        for (int i = 0; i < filesThatFit; i++) {
            StoredFile stored = storage.store("image/png", validOfSize("image/png", fileSize));
            if (first == null) {
                first = stored;
            }
        }

        assertThat(storage.usedBytes()).isEqualTo((long) filesThatFit * fileSize);
        assertThatThrownBy(() -> storage.store("image/png", validOfSize("image/png", fileSize)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(storage.usedBytes()).as("un rechazo no consume cuota").isEqualTo((long) filesThatFit * fileSize);

        storage.delete(first.key());
        assertThat(storage.usedBytes()).isEqualTo((long) (filesThatFit - 1) * fileSize);
        assertThat(storage.store("image/png", validOfSize("image/png", fileSize)).key()).isNotBlank();
    }
}
