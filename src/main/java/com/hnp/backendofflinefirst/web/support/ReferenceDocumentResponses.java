package com.hnp.backendofflinefirst.web.support;

import com.hnp.backendofflinefirst.service.ReferenceDocumentService;
import com.hnp.backendofflinefirst.storage.StorageUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;

import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/**
 * How every route that streams a reference document answers (V60) — the panel's and the
 * tablet's alike, so the headers cannot drift between them.
 *
 * <ul>
 *   <li>A {@link Resource} body: streamed from the store (disk or S3), and a {@code Range} request is answered
 *       with {@code 206} by Spring, which is what lets the bundled viewer open page 1 of a 40 MB
 *       manual before the rest has arrived.</li>
 *   <li>{@code nosniff} and {@code Content-Security-Policy: sandbox}: opened directly in a tab,
 *       the bytes are a PDF or a picture and nothing in them runs with the application's origin.</li>
 *   <li>{@code private, no-store}: phase 1 is online only; nothing is kept on the device or in a
 *       shared cache (the offline copy is roadmap §61 A phase 2).</li>
 *   <li>A document that does not exist, is withdrawn, or is not linked to the owner in the path
 *       is {@code 404} with no body — the same answer for all three, so an id cannot be probed.
 *       Refused access to the owner is {@code 403}.</li>
 * </ul>
 *
 * Errors are answered here rather than by the exception handlers, which would turn them into a
 * redirect or a JSON body that the viewer would then try to read as a PDF.
 */
@Slf4j
public final class ReferenceDocumentResponses {

    private ReferenceDocumentResponses() {
    }

    public static ResponseEntity<Resource> stream(Supplier<ReferenceDocumentService.OpenedDocument> opener) {
        ReferenceDocumentService.OpenedDocument opened;
        try {
            opened = opener.get();
        } catch (ReferenceDocumentService.DocumentNotFoundException | IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).build();
        } catch (AccessDeniedException e) {
            log.warn("Reference document refused: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        } catch (RuntimeException e) {
            // The store did not answer (roadmap §63): 503 with no body, so the viewer says «try
            // again» rather than «this document is gone». Anything else is a real failure.
            if (StorageUnavailableException.findIn(e).isPresent()) {
                log.warn("Reference document storage unavailable: {}", e.getMessage());
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
            }
            throw e;
        }
        // The type the file's signature proved at upload (PDF, JPEG or PNG), never a guess here.
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(opened.document().getMimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(opened.document().getFileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(opened.content());
    }
}
