package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.IntegrationFormQuery;
import com.hnp.backendofflinefirst.domain.IntegrationFormScope;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.storage.StorageUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The bytes of an attachment, for an integration key (V69).
 *
 * <p><b>A file is reached only through its owner, and only as the detail announces it.</b> Every
 * download names the round or the filing it belongs to, and is served only when all of these hold —
 * any one failing is the same {@code 404}, so an id cannot be probed:
 * <ol>
 *   <li>the key was allowed to download attachments ({@code api_keys.attachment_access}) — otherwise
 *       {@code 403}, before anything about the plant is read;</li>
 *   <li>the owner is one the same key may read in full: a finished round inside its category and
 *       status scope, or a submitted, approved or voided filing of a form inside its form scope.
 *       A draft — a filing reopened for correction included — is never an owner here;</li>
 *   <li>the row belongs to that owner, is live (not a voided sync's evidence, V15) and is not
 *       marked for displacement at a field's ceiling ({@code reclaimed_at});</li>
 *   <li>the owner's own answers name it — the very rule by which the detail endpoint announces an
 *       attachment. A file uploaded and never referenced is not part of the record.</li>
 * </ol>
 *
 * <p>The bytes are streamed from the {@code BlobStore}, never read into memory. A row whose file is
 * missing is a {@code 404} with its own message; a store that does not answer is a {@code 503}
 * ({@link StorageUnavailableException}), so the consumer retries rather than concluding the file is
 * gone.
 */
@Service
@RequiredArgsConstructor
public class IntegrationAttachmentService {

    private final LogSheetRepository logSheetRepository;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final FormSubmissionRepository submissionRepository;
    private final AttachmentRepository attachmentRepository;
    private final AttachmentStorageService storageService;

    /**
     * Nothing to download at this address — answered {@code 404 not_found} by the integration
     * exception handler, with the message. One type for every reason, so the reasons cannot be told
     * apart by the status.
     */
    public static class NotDownloadableException extends RuntimeException {
        public NotDownloadableException(String message) {
            super(message);
        }
    }

    /** The row (for the headers) and its bytes to stream. */
    public record OpenedAttachment(Attachment attachment, Resource content) {}

    @Transactional(readOnly = true)
    public OpenedAttachment openForLogSheet(Long logSheetId, String attachmentId, IntegrationKeyScope scope,
                                            boolean attachmentAccess) throws IOException {
        requireGrant(attachmentAccess);
        LogSheet sheet = logSheetRepository.findExposableToIntegrationById(logSheetId)
                .filter(s -> scope.permits(s.getStatus(), s.getCategoryId()))
                .orElseThrow(() -> notFound(attachmentId));
        Attachment row = liveRow(attachmentId);
        if (!logSheetId.equals(row.getLogSheetId()) || row.getFormSubmissionId() != null) {
            throw notFound(attachmentId);
        }
        Map<String, Object> answers = row.getAssetId() == null
                ? sheet.getSheetFormData()
                : logSheetEntryRepository.findFirstByLogSheetIdAndAssetId(logSheetId, row.getAssetId())
                        .map(entry -> entry.getFormData())
                        .orElse(null);
        requireReferenced(row, answers);
        return open(row);
    }

    @Transactional(readOnly = true)
    public OpenedAttachment openForFormSubmission(Long filingId, String attachmentId, IntegrationFormScope scope,
                                                  boolean attachmentAccess) throws IOException {
        requireGrant(attachmentAccess);
        if (scope == null || !scope.readsForms()) {
            // The same answer the filing's own endpoints give a key with no form access.
            throw new IntegrationKeyScope.IntegrationScopeException(
                    "This API key may not read form filings. An administrator grants it on the key's page.");
        }
        FormSubmission filing = submissionRepository.findById(filingId)
                .filter(f -> f.getStatus() != null && IntegrationFormQuery.EXPOSABLE_STATUSES.contains(f.getStatus()))
                .filter(f -> scope.allows(f.getFormDefinitionId()))
                .orElseThrow(() -> notFound(attachmentId));
        Attachment row = liveRow(attachmentId);
        if (!filingId.equals(row.getFormSubmissionId())) {
            throw notFound(attachmentId);
        }
        requireReferenced(row, filing.getFormData());
        return open(row);
    }

    private static void requireGrant(boolean attachmentAccess) {
        if (!attachmentAccess) {
            throw new IntegrationKeyScope.IntegrationScopeException(
                    "This API key may not download attachments. An administrator grants it on the key's page.");
        }
    }

    private Attachment liveRow(String attachmentId) {
        if (attachmentId == null || attachmentId.isBlank() || attachmentId.length() > 100) {
            throw notFound(attachmentId);
        }
        return attachmentRepository.findById(attachmentId)
                .filter(Attachment::isLive)
                .filter(row -> row.getReclaimedAt() == null)
                .filter(row -> row.getStorageKey() != null)
                .orElseThrow(() -> notFound(attachmentId));
    }

    private static void requireReferenced(Attachment row, Map<String, Object> answers) {
        if (!referencedIds(answers).contains(canonical(row.getId()))) {
            throw notFound(row.getId());
        }
    }

    /**
     * Every attachment id the answers name: a field's attachment or signature value, and the same in
     * any cell of a line group's rows — the places the detail endpoints look.
     */
    static Set<String> referencedIds(Map<String, Object> answers) {
        Set<String> ids = new HashSet<>();
        if (answers == null) {
            return ids;
        }
        for (Object value : answers.values()) {
            collect(value, ids);
            if (value instanceof List<?> rows) {
                for (Object row : rows) {
                    if (row instanceof Map<?, ?> cells) {
                        cells.values().forEach(cell -> collect(cell, ids));
                    }
                }
            }
        }
        return ids;
    }

    private static void collect(Object value, Collection<String> into) {
        if (AttachmentReferences.looksLikeAttachmentValue(value)) {
            AttachmentReferences.idsOf(value).forEach(id -> into.add(canonical(id)));
        }
    }

    private static String canonical(String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }

    private OpenedAttachment open(Attachment row) throws IOException {
        boolean present;
        try {
            present = storageService.exists(row.getStorageKey());
        } catch (UncheckedIOException e) {
            if (StorageUnavailableException.findIn(e).isPresent()) {
                throw StorageUnavailableException.findIn(e).get();
            }
            throw e;
        }
        if (!present) {
            throw new NotDownloadableException("The file of attachment " + row.getId()
                    + " is not available on the server. The record names it; ask the plant administrator.");
        }
        return new OpenedAttachment(row, storageService.resource(row.getStorageKey()));
    }

    private static NotDownloadableException notFound(String attachmentId) {
        return new NotDownloadableException("No downloadable attachment " + attachmentId + " on this record.");
    }
}
