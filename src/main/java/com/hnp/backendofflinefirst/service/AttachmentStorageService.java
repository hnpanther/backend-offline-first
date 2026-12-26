package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AttachmentKind;
import com.hnp.backendofflinefirst.storage.BlobStore;
import com.hnp.backendofflinefirst.storage.FilesystemBlobStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Reads and writes attachment bytes, in whichever {@link BlobStore} {@code app.storage.type}
 * chose: the filesystem under {@code app.attachments.storage-dir} (the default) or an
 * S3-compatible bucket. Keys are date-sharded ({@code 2026/08/06/<uuid>-<digest>.<ext>}) so no directory
 * ever accumulates a year of uploads — some filesystems and most file managers degrade badly past
 * a few tens of thousands of entries in one folder — and they are the same in both stores.
 *
 * <p>Three rules here are security, not tidiness:
 * <ul>
 *   <li><b>The declared content type is never trusted.</b> {@link #detectMimeType} reads the
 *       file's magic bytes. A client can label a {@code .exe} as {@code image/webp}; only the
 *       first few bytes tell the truth, and serving it back later with the claimed type would
 *       be the exploit.</li>
 *   <li><b>Storage keys are never taken from input.</b> They are generated here from the
 *       attachment id, and each store re-checks a key before any read or delete — the filesystem
 *       that the resolved path is still inside the root, S3 that the key has no {@code ..} or
 *       empty segment — otherwise a crafted key like {@code ../../etc/passwd} would escape it.</li>
 *   <li><b>Every key keeps an extension.</b> An object store that files by type
 *       (file-management's {@code /s3}) refuses a key without one, and checks the bytes against
 *       it; {@link #extensionFor} names one for every type {@link #detectMimeType} accepts.</li>
 * </ul>
 */
@Slf4j
@Service
public class AttachmentStorageService {

    /** Longest magic-byte prefix any signature below needs. */
    private static final int SNIFF_BYTES = 32;

    private final BlobStore store;

    @Autowired
    public AttachmentStorageService(BlobStore store) {
        this.store = store;
    }

    /** On the filesystem under this directory — for tests that need no Spring context. */
    public AttachmentStorageService(String storageDir) {
        this(new FilesystemBlobStore(Path.of(storageDir)));
    }

    /**
     * Writes the bytes and returns the storage key to record on the row.
     *
     * <p>The bytes are written before the row is inserted; a transaction that then rolls back leaves
     * a file no row names, which the orphan sweep removes after its grace period.
     */
    public String store(String attachmentId, byte[] content, String mimeType) throws IOException {
        String key = buildStorageKey(attachmentId, sha256Hex(content), mimeType);
        store.put(key, content, mimeType);
        return key;
    }

    public byte[] read(String storageKey) throws IOException {
        try (InputStream in = store.open(storageKey).getInputStream()) {
            return in.readAllBytes();
        }
    }

    /**
     * The stored file as a {@link Resource} to stream, never read into memory (issue B-15).
     * Returned as a response body, Spring copies it in chunks and answers a {@code Range} request
     * with {@code 206} itself — which is what lets a browser seek in a video.
     */
    public Resource resource(String storageKey) throws IOException {
        return store.open(storageKey);
    }

    /**
     * Whether the key holds bytes. A key that is not a valid key holds none; a store that does not
     * answer is an {@link UncheckedIOException}, never a {@code false} — a missing-file count must
     * not report every row because the bucket was down for a minute.
     */
    public boolean exists(String storageKey) {
        try {
            return store.exists(storageKey);
        } catch (IllegalArgumentException e) {
            return false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Which of these keys hold bytes, asked of the store as one batch — on S3 a listing per day
     * folder instead of a request per row. A store that does not answer throws, as {@link #exists}.
     */
    public Set<String> existing(Collection<String> storageKeys) {
        try {
            return store.existing(storageKeys);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Best-effort delete; a missing file is not an error, the row is the source of truth. */
    public void delete(String storageKey) {
        try {
            store.delete(storageKey);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Could not delete attachment file {}: {}", storageKey, e.getMessage());
        }
    }

    /** One stored file, described by the key a row would reference. */
    public record StoredFile(String storageKey, long sizeBytes, long lastModifiedMs) {}

    /**
     * Every stored file, keyed the way {@code attachments.storage_key} would reference it — on S3,
     * only this installation's attachment prefix.
     *
     * <p>Used only by the orphan sweep. Streamed, never collected, so a store holding a year of
     * uploads does not have to fit in memory as keys.
     *
     * @param consumer called once per file; the walk stops early if it returns false
     */
    public void forEachStoredFile(Predicate<StoredFile> consumer) throws IOException {
        store.forEach(blob -> consumer.test(new StoredFile(blob.key(), blob.sizeBytes(), blob.lastModifiedMs())));
    }

    /** Removes directories left empty by a sweep; an object store has none. */
    public int pruneEmptyDirectories() throws IOException {
        return store.pruneEmptyDirectories();
    }

    public static String sha256Hex(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * The real content type, read from the file's leading bytes.
     *
     * @return the detected type, or {@code null} when the bytes match nothing we accept —
     *         which the caller must treat as a rejection, not as "unknown but probably fine".
     */
    public static String detectMimeType(byte[] content) {
        if (content == null || content.length < 12) {
            return null;
        }
        // JPEG: FF D8 FF
        if (u(content[0]) == 0xFF && u(content[1]) == 0xD8 && u(content[2]) == 0xFF) {
            return "image/jpeg";
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (u(content[0]) == 0x89 && content[1] == 'P' && content[2] == 'N' && content[3] == 'G'
                && u(content[4]) == 0x0D && u(content[5]) == 0x0A && u(content[6]) == 0x1A && u(content[7]) == 0x0A) {
            return "image/png";
        }
        // RIFF container: "RIFF" ... then "WEBP" at offset 8. Same container also carries WAV.
        if (content[0] == 'R' && content[1] == 'I' && content[2] == 'F' && content[3] == 'F') {
            if (content[8] == 'W' && content[9] == 'E' && content[10] == 'B' && content[11] == 'P') {
                return "image/webp";
            }
            if (content[8] == 'W' && content[9] == 'A' && content[10] == 'V' && content[11] == 'E') {
                return "audio/wav";
            }
        }
        // Matroska/WebM (EBML): 1A 45 DF A3. Audio and video share it, so the caller's expected
        // kind decides which label applies — see resolveWebmType.
        if (u(content[0]) == 0x1A && u(content[1]) == 0x45 && u(content[2]) == 0xDF && u(content[3]) == 0xA3) {
            return "application/x-matroska";
        }
        // MP4 / M4A family: "ftyp" at offset 4.
        if (content[4] == 'f' && content[5] == 't' && content[6] == 'y' && content[7] == 'p') {
            String brand = new String(content, 8, 4).toLowerCase(Locale.ROOT);
            return brand.startsWith("m4a") ? "audio/mp4" : "video/mp4";
        }
        // OGG: "OggS"
        if (content[0] == 'O' && content[1] == 'g' && content[2] == 'g' && content[3] == 'S') {
            return "audio/ogg";
        }
        // MP3: ID3 tag, or a frame sync FF Ex/Fx
        if (content[0] == 'I' && content[1] == 'D' && content[2] == '3') {
            return "audio/mpeg";
        }
        if (u(content[0]) == 0xFF && (u(content[1]) & 0xE0) == 0xE0) {
            return "audio/mpeg";
        }
        return null;
    }

    /**
     * Resolves the ambiguous Matroska container against what the field expects.
     *
     * <p>{@code MediaRecorder} produces {@code audio/webm} and {@code video/webm} with an
     * identical EBML header, so the bytes alone cannot separate them. Deciding by the field's
     * declared kind is safe because the kind is server-side data, not client input.
     */
    public static String resolveWebmType(String detected, AttachmentKind expectedKind) {
        if (!"application/x-matroska".equals(detected)) {
            return detected;
        }
        return expectedKind == AttachmentKind.AUDIO ? "audio/webm" : "video/webm";
    }

    /** Whether a detected type is acceptable for the field's kind. */
    public static boolean matchesKind(String mimeType, AttachmentKind kind) {
        if (mimeType == null || kind == null) {
            return false;
        }
        return switch (kind) {
            case IMAGE -> mimeType.startsWith("image/");
            case AUDIO -> mimeType.startsWith("audio/");
            case VIDEO -> mimeType.startsWith("video/");
        };
    }

    /**
     * The id and the start of the bytes' own digest. Two requests that send one id at the same moment
     * both store before either has a row (issue R-48), and with the id alone the one that is then
     * refused would have replaced the bytes the other's row describes.
     */
    static String buildStorageKey(String attachmentId, String sha256, String mimeType) {
        LocalDate today = LocalDate.now();
        return String.format("%04d/%02d/%02d/%s-%s%s",
                today.getYear(), today.getMonthValue(), today.getDayOfMonth(),
                sanitiseId(attachmentId), sha256.substring(0, 12), extensionFor(mimeType));
    }

    /**
     * The id becomes part of a filesystem path, so it must already be usable as one.
     *
     * <p>This used to <b>strip</b> anything outside {@code [A-Za-z0-9-]} and carry on, which made
     * {@code abc!} and {@code abc@} name the same file — and because the file is written before
     * the row is inserted, the loser's bytes replaced the winner's while the database rolled back
     * without them. Refusing instead is what makes a storage key belong to exactly one id.
     *
     * <p>{@link com.hnp.backendofflinefirst.domain.AttachmentIds} is the boundary that normally
     * enforces this; the check is repeated here because this class builds the path, and a defence
     * that lives only in the caller is one refactor away from being absent.
     */
    private static String sanitiseId(String attachmentId) {
        String id = attachmentId == null ? "" : attachmentId;
        if (id.isBlank() || !id.equals(id.replaceAll("[^A-Za-z0-9-]", ""))) {
            throw new IllegalArgumentException("Attachment id is not usable as a file name.");
        }
        return id;
    }

    static String extensionFor(String mimeType) {
        if (mimeType == null) return "";
        return switch (mimeType) {
            case "image/webp" -> ".webp";
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "audio/webm" -> ".weba";
            case "audio/ogg" -> ".ogg";
            case "audio/mpeg" -> ".mp3";
            case "audio/mp4" -> ".m4a";
            case "audio/wav" -> ".wav";
            case "video/webm" -> ".webm";
            case "video/mp4" -> ".mp4";
            default -> "";
        };
    }

    private static int u(byte b) {
        return b & 0xFF;
    }

    /** Reads a stream fully, refusing anything over the cap without buffering the whole body. */
    public static byte[] readAtMost(InputStream in, long maxBytes) throws IOException {
        byte[] all = in.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE));
        if (all.length > maxBytes) {
            throw new IllegalArgumentException("Attachment exceeds the maximum allowed size.");
        }
        return all;
    }

    /** Exposed for the sniffing tests; production code sniffs the whole array. */
    static int sniffLength() {
        return SNIFF_BYTES;
    }
}
