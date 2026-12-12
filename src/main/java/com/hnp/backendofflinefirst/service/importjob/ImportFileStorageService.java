package com.hnp.backendofflinefirst.service.importjob;

import com.hnp.backendofflinefirst.config.ImportStorageProperties;
import com.hnp.backendofflinefirst.storage.BlobStore;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The Excel file of a master-data import job while the job lasts, kept in the {@code imports/}
 * namespace of the one {@link BlobStore} backend (roadmap §63): on the filesystem under
 * {@code app.import.storage-path}, as before, and in a bucket under {@code <prefix>imports/}.
 *
 * <p>{@code import_jobs.file_path} records the key ({@code <jobUuid>-<safe name>.xlsx}). A row
 * written before 2026-12-12 holds the absolute path of the file instead; {@link #keyOf} turns one
 * inside the import directory back into the same key, so a job queued across the upgrade still
 * runs on the filesystem.
 *
 * <p>POI needs random access to an {@code .xlsx}, so a job reads a request temporary:
 * {@link #stage} for the upload being submitted, {@link #fetch} for a stored one. The caller deletes
 * it ({@link #deleteTemporary}); it is the one place an import file is on local disk whatever the
 * backend.
 */
@Service
@Slf4j
public class ImportFileStorageService {

    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ImportStorageProperties properties;
    private final BlobStore store;

    public ImportFileStorageService(ImportStorageProperties properties,
                                    @Qualifier("importBlobStore") BlobStore store) {
        this.properties = properties;
        this.store = store;
    }

    @PostConstruct
    void logStorageConfig() {
        log.info("[IMPORT_STORAGE] import files are kept in {}", store.describe());
    }

    /** Copies the upload to a request temporary, to count its rows before anything is stored. */
    public Path stage(MultipartFile file) throws IOException {
        Path temp = Files.createTempFile("import-", ".xlsx");
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            deleteTemporary(temp);
            throw e;
        }
        return temp;
    }

    /**
     * Writes a staged upload to the store and returns the key to record in
     * {@code import_jobs.file_path}.
     */
    public String store(String jobUuid, String originalName, Path staged) throws IOException {
        String original = originalName != null ? originalName : "import.xlsx";
        String key = jobUuid + "-" + original.replaceAll("[^a-zA-Z0-9._\\-]", "_");
        store.putFile(key, staged, XLSX);
        log.info("[IMPORT_STORAGE] stored jobUuid={} key={} size={} bytes", jobUuid, key, Files.size(staged));
        return key;
    }

    /**
     * Copies the stored file to a request temporary for the job to read.
     *
     * @throws NoSuchFileException the row names no stored file
     */
    public Path fetch(String filePath) throws IOException {
        String key = keyOf(filePath);
        if (key == null) {
            throw new NoSuchFileException(String.valueOf(filePath));
        }
        Resource resource = store.open(key);
        if (!resource.exists()) {
            throw new NoSuchFileException(key);
        }
        Path temp = Files.createTempFile("import-", ".xlsx");
        try (InputStream in = resource.getInputStream()) {
            Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            deleteTemporary(temp);
            throw e;
        }
        return temp;
    }

    /**
     * Whether the row's file is stored. A store that does not answer throws; it is not «missing».
     */
    public boolean exists(String filePath) throws IOException {
        String key = keyOf(filePath);
        if (key == null) {
            return false;
        }
        try {
            return store.exists(key);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Best effort: the job is over, and a file left behind costs disk, not correctness. */
    public void deleteQuietly(String filePath) {
        String key = keyOf(filePath);
        if (key == null) {
            log.debug("[IMPORT_STORAGE] delete skipped — no key in {}", filePath);
            return;
        }
        try {
            store.delete(key);
            log.info("[IMPORT_STORAGE] deleted key={}", key);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("[IMPORT_STORAGE] delete failed key={}: {}", key, e.getMessage());
        }
    }

    // ---------------------------------------------------------------------------------------
    // Other files of the imports namespace: the lookup-list preview (LookupImportService)
    // ---------------------------------------------------------------------------------------

    /** Writes a staged file at a key of the namespace, such as {@code lookup-previews/<list>-<token>.xlsx}. */
    public void putFile(String key, Path staged, String contentType) throws IOException {
        store.putFile(key, staged, contentType);
    }

    /** Writes a small value — a preview's original file name — at a key of the namespace. */
    public void putBytes(String key, byte[] content, String contentType) throws IOException {
        store.put(key, content, contentType);
    }

    /**
     * The bytes at a key, read whole: a preview file is bounded by the multipart limit.
     *
     * @throws NoSuchFileException nothing is stored there
     */
    public byte[] readAll(String key) throws IOException {
        Resource resource = store.open(key);
        if (!resource.exists()) {
            throw new NoSuchFileException(key);
        }
        try (InputStream in = resource.getInputStream()) {
            return in.readAllBytes();
        }
    }

    /** Removes a key; a key that holds nothing is not an error. */
    public void delete(String key) throws IOException {
        store.delete(key);
    }

    /** Every object under one folder of the namespace — never the whole namespace's import jobs. */
    public void forEachUnder(String folder, java.util.function.Predicate<BlobStore.StoredBlob> consumer)
            throws IOException {
        store.forEachUnder(folder, consumer);
    }

    /** Removes a request temporary; quiet, since it is in the JVM temp directory either way. */
    public void deleteTemporary(Path temp) {
        if (temp == null) {
            return;
        }
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            log.warn("[IMPORT_STORAGE] could not delete temporary {}: {}", temp, e.getMessage());
        }
    }

    /**
     * The store key a row's {@code file_path} names: the value itself, or — for a row written before
     * 2026-12-12 — its absolute path made relative to the import directory. An absolute path outside
     * that directory names nothing.
     */
    String keyOf(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return null;
        }
        Path path;
        try {
            path = Path.of(filePath);
        } catch (RuntimeException e) {
            return null;
        }
        if (!path.isAbsolute() && !filePath.startsWith("/") && !filePath.startsWith("\\")) {
            return filePath.replace('\\', '/');
        }
        Path root = Path.of(properties.getStoragePath()).toAbsolutePath().normalize();
        Path normalised = path.toAbsolutePath().normalize();
        if (!normalised.startsWith(root) || normalised.equals(root)) {
            return null;
        }
        return root.relativize(normalised).toString().replace('\\', '/');
    }
}
