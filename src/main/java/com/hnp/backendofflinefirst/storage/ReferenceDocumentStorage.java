package com.hnp.backendofflinefirst.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Reference-document bytes (V60, roadmap §61 A): PDF manuals, and since 2026-12-12 JPG and PNG
 * pictures (a nameplate, a P&amp;ID sheet scanned as an image). They are kept in the
 * {@code reference-documents/} namespace of the one {@link BlobStore} backend
 * {@code app.storage.type} chooses (roadmap §63): on the filesystem the directory
 * {@code app.reference-documents.storage-dir}, as before, and in a bucket
 * {@code <prefix>reference-documents/}.
 *
 * <p>An upload is <b>streamed</b> to a request temporary, hashed and measured on the way, and only
 * once it is complete and has passed the checks is it written to the store, so a refused or broken
 * upload never leaves an object a row could point at, and a 50 MB manual is never held in memory.
 * The server never parses, renders or thumbnails a file: the only check on the content is its
 * signature, and the stored type is the one the signature proves, never the declared one or the
 * file name's.
 */
@Slf4j
@Component
public class ReferenceDocumentStorage {

    public static final String PDF = "application/pdf";
    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";

    /** The PDF specification lets the header start anywhere in the first 1024 bytes. */
    static final int HEADER_WINDOW = 1024;
    private static final byte[] PDF_SIGNATURE = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    static final String REFUSED_TYPE = "فقط فایل PDF، JPG یا PNG پذیرفته می‌شود.";

    private final BlobStore store;

    @Autowired
    public ReferenceDocumentStorage(@Qualifier("referenceDocumentBlobStore") BlobStore store) {
        this.store = store;
    }

    /** On the filesystem under this directory — for tests that need no Spring context. */
    public ReferenceDocumentStorage(String storageDir) {
        this(new FilesystemBlobStore(Path.of(storageDir)));
    }

    /** What an upload became: the key a row records, its size, its SHA-256 and its proven type. */
    public record StoredDocument(String storageKey, long sizeBytes, String sha256, String mimeType) {
    }

    /** Refused content: the message is the operator's, in Persian. */
    public static class RejectedDocumentException extends IllegalArgumentException {
        public RejectedDocumentException(String message) {
            super(message);
        }
    }

    /** Whether this is a type a reference document may have: PDF, JPEG or PNG. */
    public static boolean isAccepted(String mimeType) {
        return PDF.equals(mimeType) || JPEG.equals(mimeType) || PNG.equals(mimeType);
    }

    /** Whether the type is a picture, which the viewers show as an image rather than through pdf.js. */
    public static boolean isImage(String mimeType) {
        return JPEG.equals(mimeType) || PNG.equals(mimeType);
    }

    /**
     * Streams the upload into the store and returns its key, size, digest and type.
     *
     * @throws RejectedDocumentException empty, over {@code maxBytes}, or not a PDF, JPEG or PNG —
     *                                   nothing is kept
     */
    public StoredDocument store(InputStream in, long maxBytes) throws IOException {
        Path temp = Files.createTempFile("reference-document-", ".part");
        try {
            MessageDigest digest = sha256();
            byte[] head = new byte[HEADER_WINDOW];
            int headLength = 0;
            long total = 0;
            byte[] buffer = new byte[64 * 1024];
            try (OutputStream out = Files.newOutputStream(temp)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) {
                        throw new RejectedDocumentException("حجم فایل از سقف مجاز ("
                                + (maxBytes / (1024 * 1024)) + " مگابایت) بیشتر است.");
                    }
                    if (headLength < HEADER_WINDOW) {
                        int copy = Math.min(read, HEADER_WINDOW - headLength);
                        System.arraycopy(buffer, 0, head, headLength, copy);
                        headLength += copy;
                    }
                    digest.update(buffer, 0, read);
                    out.write(buffer, 0, read);
                }
            }
            if (total == 0) {
                throw new RejectedDocumentException("فایل خالی است.");
            }
            String mimeType = detectType(head, headLength);
            if (mimeType == null) {
                throw new RejectedDocumentException(REFUSED_TYPE);
            }
            String key = newKey(mimeType);
            store.putFile(key, temp, mimeType);
            return new StoredDocument(key, total, HexFormat.of().formatHex(digest.digest()), mimeType);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** The stored bytes as a resource to stream; Spring answers a {@code Range} with {@code 206}. */
    public Resource open(String storageKey) throws IOException {
        Resource resource = store.open(storageKey);
        if (!resource.exists()) {
            throw new NoSuchFileException(storageKey);
        }
        return resource;
    }

    /**
     * Removes a file no row will ever name — the rollback of an upload whose row was not written.
     * Failure is logged, not thrown: the transaction has already failed for its own reason.
     */
    public void deleteQuietly(String storageKey) {
        try {
            store.delete(storageKey);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Could not remove the reference document file of a rolled-back upload ({}): {}",
                    storageKey, e.getMessage());
        }
    }

    public String describe() {
        return store.describe();
    }

    /** The type the leading bytes prove, or {@code null} for anything this store refuses. */
    static String detectType(byte[] head, int length) {
        if (startsWith(head, length, PNG_SIGNATURE)) {
            return PNG;
        }
        if (startsWith(head, length, JPEG_SIGNATURE)) {
            return JPEG;
        }
        return isPdf(head, length) ? PDF : null;
    }

    private static boolean startsWith(byte[] head, int length, byte[] signature) {
        if (length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if (head[i] != signature[i]) {
                return false;
            }
        }
        return true;
    }

    /** Whether the leading bytes carry {@code %PDF-} within the header window. */
    static boolean isPdf(byte[] head, int length) {
        outer:
        for (int i = 0; i + PDF_SIGNATURE.length <= length; i++) {
            for (int j = 0; j < PDF_SIGNATURE.length; j++) {
                if (head[i + j] != PDF_SIGNATURE[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /** {@code yyyy/MM/dd/<uuid>.<ext>}: generated here, never taken from a request. */
    static String newKey(String mimeType) {
        LocalDate today = LocalDate.now();
        String extension = switch (mimeType) {
            case JPEG -> "jpg";
            case PNG -> "png";
            default -> "pdf";
        };
        return String.format("%04d/%02d/%02d/%s.%s", today.getYear(), today.getMonthValue(),
                today.getDayOfMonth(), UUID.randomUUID(), extension);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
