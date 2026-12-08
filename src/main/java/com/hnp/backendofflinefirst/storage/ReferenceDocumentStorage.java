package com.hnp.backendofflinefirst.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Where reference-document bytes live (V60, roadmap §61 A): a directory on the server,
 * {@code app.reference-documents.storage-dir} — by default the directory the template guides were
 * given in V1, which the backup job already copies (docs/backup.md). Always the local disk, whatever
 * {@code app.storage.type} says for attachments: a few long-lived documents, backed up with the
 * database, not per-round evidence.
 *
 * <p>An upload is <b>streamed</b> to a temporary file beside its destination, hashed on the way,
 * and moved into place only once it is complete and has passed the checks, so a refused or
 * broken upload never leaves a file a row could point at, and a 50 MB manual is never held in
 * memory. The server never parses, renders or thumbnails a PDF: the only check on the content is
 * its signature.
 */
@Slf4j
@Component
public class ReferenceDocumentStorage {

    /** Anything else is refused: the only type phase 1 publishes. */
    public static final String PDF = "application/pdf";

    /** The PDF specification lets the header start anywhere in the first 1024 bytes. */
    static final int HEADER_WINDOW = 1024;
    private static final byte[] PDF_SIGNATURE = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private final Path root;

    public ReferenceDocumentStorage(@Value("${app.reference-documents.storage-dir}") String storageDir) {
        this.root = Path.of(storageDir).toAbsolutePath().normalize();
    }

    /** What an upload became: the key a row records, its size and its SHA-256. */
    public record StoredDocument(String storageKey, long sizeBytes, String sha256) {
    }

    /** Refused content: the message is the operator's, in Persian. */
    public static class RejectedDocumentException extends IllegalArgumentException {
        public RejectedDocumentException(String message) {
            super(message);
        }
    }

    /**
     * Streams the upload into the store and returns its key, size and digest.
     *
     * @throws RejectedDocumentException empty, over {@code maxBytes}, or not a PDF — nothing is kept
     */
    public StoredDocument store(InputStream in, long maxBytes) throws IOException {
        String key = newKey();
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".upload-", ".part");
        boolean kept = false;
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
            if (!isPdf(head, headLength)) {
                throw new RejectedDocumentException("فقط فایل PDF پذیرفته می‌شود.");
            }
            move(temp, target);
            kept = true;
            return new StoredDocument(key, total, HexFormat.of().formatHex(digest.digest()));
        } finally {
            if (!kept) {
                Files.deleteIfExists(temp);
            }
        }
    }

    /** The stored bytes as a resource to stream; Spring answers a {@code Range} with {@code 206}. */
    public Resource open(String storageKey) throws IOException {
        Path path = resolve(storageKey);
        if (!Files.isRegularFile(path)) {
            throw new NoSuchFileException(storageKey);
        }
        return new PathResource(path);
    }

    /**
     * Removes a file no row will ever name — the rollback of an upload whose row was not written.
     * Failure is logged, not thrown: the transaction has already failed for its own reason.
     */
    public void deleteQuietly(String storageKey) {
        try {
            Files.deleteIfExists(resolve(storageKey));
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Could not remove the reference document file of a rolled-back upload ({}): {}",
                    storageKey, e.getMessage());
        }
    }

    public String describe() {
        return root.toString();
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

    /** {@code yyyy/MM/dd/<uuid>.pdf}: generated here, never taken from a request. */
    static String newKey() {
        LocalDate today = LocalDate.now();
        return String.format("%04d/%02d/%02d/%s.pdf", today.getYear(), today.getMonthValue(),
                today.getDayOfMonth(), UUID.randomUUID());
    }

    /** The key's path, refusing one that would leave the root — a row is data, not a path. */
    Path resolve(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("Storage key is empty.");
        }
        Path path = root.resolve(storageKey).normalize();
        if (!path.startsWith(root) || path.equals(root)) {
            throw new IllegalArgumentException("Storage key leaves the documents directory.");
        }
        return path;
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
