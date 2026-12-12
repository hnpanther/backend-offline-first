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
 * The reference-document store keeps a file only once it is complete and is a PDF, JPEG or PNG,
 * and never lets a stored key name a path outside its own directory.
 */
class ReferenceDocumentStorageTest {

    @TempDir Path root;

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};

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
                .hasMessage("فقط فایل PDF، JPG یا PNG پذیرفته می‌شود.");
        assertThat(regularFiles()).isZero();
    }

    @Test
    void storesAJpegAndAPngAsThePicturesTheirSignaturesProve() throws Exception {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());

        ReferenceDocumentStorage.StoredDocument jpeg = storage.store(new ByteArrayInputStream(JPEG), 1_000);
        ReferenceDocumentStorage.StoredDocument png = storage.store(new ByteArrayInputStream(PNG), 1_000);

        assertThat(jpeg.mimeType()).isEqualTo("image/jpeg");
        assertThat(jpeg.storageKey()).endsWith(".jpg");
        assertThat(png.mimeType()).isEqualTo("image/png");
        assertThat(png.storageKey()).endsWith(".png");
        assertThat(Files.readAllBytes(root.resolve(png.storageKey()))).isEqualTo(PNG);
        assertThat(storage.store(new ByteArrayInputStream(PDF), 1_000).mimeType()).isEqualTo("application/pdf");
    }

    /**
     * The type is what the bytes are, never what the name says: a GIF, a WebP, an SVG (which can
     * carry script) or a «.png» that is HTML are all refused.
     */
    @Test
    void refusesOtherPicturesAndAFileThatOnlyLooksLikeOne() {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());
        byte[] gif = "GIF89a....".getBytes(StandardCharsets.US_ASCII);
        byte[] webp = "RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.US_ASCII);
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8);
        byte[] truncatedPng = {(byte) 0x89, 'P', 'N', 'G'};

        for (byte[] content : new byte[][] {gif, webp, svg, truncatedPng}) {
            assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(content), 1_000))
                    .isInstanceOf(ReferenceDocumentStorage.RejectedDocumentException.class);
        }
        assertThat(ReferenceDocumentStorage.isAccepted("image/gif")).isFalse();
        assertThat(ReferenceDocumentStorage.isImage("image/png")).isTrue();
        assertThat(ReferenceDocumentStorage.isImage("application/pdf")).isFalse();
    }

    /** No upload, accepted or refused, leaves a request temporary behind in the JVM temp directory. */
    @Test
    void leavesNoTemporaryBehind() throws Exception {
        ReferenceDocumentStorage storage = new ReferenceDocumentStorage(root.toString());
        long before = temporaries();

        storage.store(new ByteArrayInputStream(PDF), 1_000);
        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream("nope".getBytes(StandardCharsets.UTF_8)), 1_000))
                .isInstanceOf(ReferenceDocumentStorage.RejectedDocumentException.class);
        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(PDF), 3))
                .isInstanceOf(ReferenceDocumentStorage.RejectedDocumentException.class);

        assertThat(temporaries()).isEqualTo(before);
    }

    private static long temporaries() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(p -> p.getFileName().toString().startsWith("reference-document-")).count();
        }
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
