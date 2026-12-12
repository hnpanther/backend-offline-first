package com.hnp.backendofflinefirst.storage;

import java.io.IOException;
import java.util.Optional;

/**
 * The file store did not answer: an S3-compatible store that cannot be reached, timed out, or
 * answered with a server error (5xx). It is <b>not</b> a missing file
 * ({@link java.nio.file.NoSuchFileException}) and not a refusal (a 4xx such as a type the store's
 * upload policy forbids, AGENTS.md #274). Those stay plain {@link IOException}s.
 *
 * <p>It is an {@link IOException}, so every caller that already handles a failed read or write
 * keeps working. The API answers it with {@code 503 STORAGE_UNAVAILABLE} and the panel with
 * «فضای ذخیره‌سازی فایل در دسترس نیست…», even when a service wrapped it in another exception
 * ({@link #findIn}).
 */
public class StorageUnavailableException extends IOException {

    /** The API's error code for it. */
    public static final String CODE = "STORAGE_UNAVAILABLE";

    public StorageUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    /** This exception in the cause chain of {@code error}, if a service wrapped it on the way up. */
    public static Optional<StorageUnavailableException> findIn(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current instanceof StorageUnavailableException unavailable) {
                return Optional.of(unavailable);
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return Optional.empty();
    }
}
