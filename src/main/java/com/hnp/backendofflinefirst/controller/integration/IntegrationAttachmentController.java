package com.hnp.backendofflinefirst.controller.integration;

import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.security.IntegrationApiKeyFilter;
import com.hnp.backendofflinefirst.security.IntegrationClient;
import com.hnp.backendofflinefirst.service.ApiKeyScopeService;
import com.hnp.backendofflinefirst.service.IntegrationAttachmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The bytes of an attachment the detail endpoints announce (V69), at the {@code contentPath} each
 * attachment carries.
 *
 * <p>No {@code @PreAuthorize}, for the reason {@link IntegrationLogSheetController} gives. What
 * decides is {@link IntegrationAttachmentService}: the key's attachment grant, then the owner as the
 * same key reads it, then the owner's own answers.
 *
 * <p>The response is the file itself, streamed: its verified type, its length, a strong
 * {@code ETag} from the SHA-256 recorded at upload (a repeated request with {@code If-None-Match}
 * answers {@code 304} without reading the store), {@code Range} answered with {@code 206} by Spring,
 * {@code Content-Disposition: attachment}, {@code nosniff}, and {@code private, no-store} — a plant
 * photograph is not kept by a proxy on the way.
 */
@RestController
@RequestMapping("/integration/v1")
@RequiredArgsConstructor
@Tag(name = "Integration API",
        description = "Read-only access to finished log sheets and form filings for third-party systems. "
                + "Authenticated with an API key in the X-API-Key header — never a user session or a JWT.")
public class IntegrationAttachmentController {

    /** The hex SHA-256 of the bytes, beside the ETag, for a consumer that checks integrity. */
    public static final String SHA256_HEADER = "X-Content-SHA256";

    private final IntegrationAttachmentService attachmentService;
    private final ApiKeyScopeService apiKeyScopeService;

    @Operation(summary = "Download one attachment of a finished log sheet",
            description = """
                    Streams the file at the contentPath the log sheet's detail announced. Requires a key
                    an administrator allowed to download attachments (403 otherwise). 404 when the round
                    is not one this key may read, when the attachment is not that round's, is not named
                    by its answers, or its file is missing — indistinguishable on purpose. Supports
                    If-None-Match (304) and Range (206).
                    """)
    @GetMapping("/log-sheets/{id}/attachments/{attachmentId}/content")
    public ResponseEntity<Resource> logSheetAttachment(
            @PathVariable Long id,
            @PathVariable String attachmentId,
            @Parameter(hidden = true) @AuthenticationPrincipal IntegrationClient client,
            HttpServletRequest request) throws IOException {
        IntegrationAttachmentService.OpenedAttachment opened = attachmentService.openForLogSheet(
                id, attachmentId, apiKeyScopeService.scopeOf(client), apiKeyScopeService.attachmentAccessOf(client));
        return respond(opened, request);
    }

    @Operation(summary = "Download one attachment of a finished form filing",
            description = """
                    Streams the file at the contentPath the filing's detail announced — a field's photo,
                    a signature's drawing or a photo on a line. Requires a key allowed to download
                    attachments and allowed that form (403 when it may read no form at all). 404 for a
                    draft, a form outside the key's list, or an attachment the filing does not name.
                    Supports If-None-Match (304) and Range (206).
                    """)
    @GetMapping("/form-submissions/{id}/attachments/{attachmentId}/content")
    public ResponseEntity<Resource> formSubmissionAttachment(
            @PathVariable Long id,
            @PathVariable String attachmentId,
            @Parameter(hidden = true) @AuthenticationPrincipal IntegrationClient client,
            HttpServletRequest request) throws IOException {
        IntegrationAttachmentService.OpenedAttachment opened = attachmentService.openForFormSubmission(
                id, attachmentId, apiKeyScopeService.formScopeOf(client), apiKeyScopeService.attachmentAccessOf(client));
        return respond(opened, request);
    }

    private static ResponseEntity<Resource> respond(IntegrationAttachmentService.OpenedAttachment opened,
                                                    HttpServletRequest request) {
        Attachment row = opened.attachment();
        request.setAttribute(IntegrationApiKeyFilter.RESULT_COUNT_ATTRIBUTE, 1);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                // The type the file's magic bytes proved at upload, never the uploader's claim.
                .contentType(MediaType.parseMediaType(row.getMimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(fileName(row)).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().cachePrivate());
        if (row.getSha256() != null && !row.getSha256().isBlank()) {
            // Spring answers a matching If-None-Match with 304 from this header alone.
            response.eTag("\"" + row.getSha256() + "\"").header(SHA256_HEADER, row.getSha256());
        }
        return response.body(opened.content());
    }

    /** {@code <attachment id>.<the stored extension>} — the id is the name; nothing from the client. */
    static String fileName(Attachment row) {
        String key = row.getStorageKey();
        int dot = key == null ? -1 : key.lastIndexOf('.');
        String extension = dot < 0 || dot < key.lastIndexOf('/') ? "" : key.substring(dot);
        return row.getId() + extension;
    }
}
