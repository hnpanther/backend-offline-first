package com.hnp.backendofflinefirst.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The reference-document store keeps a file only once it is complete and is a PDF, and never
 * lets a stored key name a path outside its own directory.
 */
class ReferenceDocumentStorageTest {

    @TempDir Path root;

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    @Test
    void storesAPdfUnderAGeneratedKeyWithItsSizeAndDigest() throws Exception {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());

        ReferenceDocumentStorage.StoredDocument stored = storage.store(new ByteArrayInputStream(PDF), 1_000);

        assertThat(stored.storageKey()).matches("\\d{4}/\\d{2}/\\d{2}/[0-9a-f-]{36}\\.pdf");
        assertThat(stored.sizeBytes()).isEqualTo(PDF.length);
        assertThat(stored.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(PDF)));
        assertThat(Files.readAllBytes(root.resolve(stored.storageKey()))).isEqualTo(PDF);
        assertThat(partFiles()).isZero();
        assertThat(storage.open(stored.storageKey()).contentLength()).isEqualTo(PDF.length);
    }

    @Test
    void acceptsAHeaderThatStartsLaterInsideTheFirstKilobyte() throws Exception {
        // The PDF specification allows junk before %PDF- (some scanners write a few bytes of it).
        byte[] padded = new byte[600 + PDF.length];
        System.arraycopy(PDF, 0, padded, 600, PDF.length);
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());

        assertThat(storage.store(new ByteArrayInputStream(padded), 10_000).sizeBytes()).isEqualTo(padded.length);
    }

    @Test
    void refusesAHeaderBeyondTheFirstKilobyte() {
        byte[] late = new byte[ReferenceDocumentStorage.HEADER_WINDOW + PDF.length];
        System.arraycopy(PDF, 0, late, ReferenceDocumentStorage.HEADER_WINDOW, PDF.length);
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());

        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(late), 10_000))
                .isInstanceOf(ReferenceDocumentStorage.RejectedDocumentException.class);
    }

    @Test
    void refusesWhatIsNotAPdfAndKeepsNothing() throws Exception {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(html), 1_000))
                .isInstanceOf(ReferenceDocumentStorage.RejectedDocumentException.class)
                .hasMessage("فقط فایل PDF پذیرفته می‌شود.");
        assertThat(regularFiles()).isZero();
    }

    @Test
    void refusesAnEmptyFile() throws Exception {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());

        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(new byte[0]), 1_000))
                .isInstanceOf(ReferenceDocumentStorage.RejectedDocumentException.class)
                .hasMessage("فایل خالی است.");
        assertThat(regularFiles()).isZero();
    }

    @Test
    void refusesAFileOverTheLimitWithoutKeepingThePartWritten() throws Exception {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());

        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(PDF), PDF.length - 1))
                .isInstanceOf(ReferenceDocumentStorage.RejectedDocumentException.class)
                .hasMessageContaining("حجم فایل");
        assertThat(regularFiles()).isZero();
    }

    @Test
    void aKeyCannotLeaveTheDirectory() {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.resolve("docs").toString());

        assertThatThrownBy(() -> storage.open("../outside.pdf")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.open("2026/../../outside.pdf")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.open(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.open(root.resolve("x.pdf").toAbsolutePath().toString()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMissingFileIsReportedAsMissing() {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());

        assertThatThrownBy(() -> storage.open("2026/01/01/none.pdf")).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void deleteQuietlyRemovesTheFileAndSwallowsABadKey() throws Exception {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());
        String key = storage.store(new ByteArrayInputStream(PDF), 1_000).storageKey();

        storage.deleteQuietly(key);
        storage.deleteQuietly("../../etc/passwd");

        assertThat(Files.exists(root.resolve(key))).isFalse();
    }

    private long partFiles() throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".part")).count();
        }
    }

    private long regularFiles() throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).count();
        }
    }
}
