package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AttachmentIds;
import com.hnp.backendofflinefirst.domain.AttachmentKind;
import com.hnp.backendofflinefirst.domain.FieldDependencies;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import org.springframework.security.access.AccessDeniedException;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRevisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Comparator;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Creating, reading and deleting log-sheet attachments.
 *
 * <p><b>Access is always decided by the owning log sheet</b>, never by knowing an id. Every
 * method here starts by resolving the sheet through {@link LogSheetAccessService}, which
 * applies the same unit-scope rule the rest of the app uses. A UUID in a URL is not a
 * capability: without this, anyone who saw one photo's link could enumerate plant imagery.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttachmentService {

    private final AttachmentRepository attachmentRepository;
    private final LogSheetEntryRevisionRepository revisionRepository;
    private final LogSheetVoidSubmissionRepository voidSubmissionRepository;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final LogSheetAccessService logSheetAccessService;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final LogSheetFieldService sheetFieldService;
    private final LogSheetRevisionRepository sheetRevisionRepository;
    private final LogSheetRepository logSheetRepository;
    private final FormAccessService formAccessService;
    private final FormFieldService formFieldService;
    private final AttachmentStorageService storageService;

    private final PlatformTransactionManager transactionManager;
    private final AppSettingsService appSettingsService;
    private final com.hnp.backendofflinefirst.repository.FormVerificationCheckRepository verificationCheckRepository;

    @Value("${app.attachments.max-file-size-bytes}")
    private long maxFileSizeBytes;

    /**
     * Per-kind byte ceilings.
     *
     * <p>Deliberately <em>not</em> in the admin Settings page: an administrator reasons in
     * "how many photos", not in megabytes, and a byte cap set by hand is far likelier to be
     * wrong than useful. These are properties so an operator of the server can still raise
     * them, with the global {@code max-file-size-bytes} as the outer ceiling.
     *
     * <p>The video number is the one that matters. A 480p / 700 kbps capture runs about
     * 90 KB/s, so two minutes lands near 11 MB; 20 MB leaves headroom for a high-motion scene
     * where the encoder overshoots its bitrate hint, without letting a 100 MB file through.
     */
    @Value("${app.attachments.max-image-bytes:5242880}")
    private long maxImageBytes;

    @Value("${app.attachments.max-audio-bytes:5242880}")
    private long maxAudioBytes;

    @Value("${app.attachments.max-video-bytes:20971520}")
    private long maxVideoBytes;

    /**
     * Stores an uploaded file and records it.
     *
     * <p><b>Idempotent by the client-minted id.</b> An upload that succeeded server-side but
     * whose response never reached the tablet will be retried with the same id; returning the
     * existing row keeps that from producing a duplicate photo. The bytes are not rewritten:
     * the first upload won, and a differing retry almost certainly means a client bug rather
     * than a genuine correction.
     */
    /**
     * Reads an upload straight from the request, refusing an oversized one before it is buffered.
     *
     * <p><b>This is the overload every controller should call.</b> The {@code byte[]} form below
     * checks the size only after the whole body is already in heap, and the container's own
     * {@code spring.servlet.multipart.max-file-size} is 50 MB because the Excel import needs it —
     * twice this service's own 25 MB ceiling. So a caller that materialises first hands the JVM
     * up to 50 MB per concurrent request to hold and then throw away, and the protection that
     * exists to prevent exactly that ({@link AttachmentStorageService#readAtMost}) was written,
     * tested, and then not used by anything.
     *
     * <p>The cap applied here is the outer ceiling. The per-kind limits (5 MB image, 20 MB video)
     * are checked further down, once the content is known to be small enough to look at.
     */
    /** Refuses a file taken for another round that once had this id ({@link LogSheet#isRound}). */
    public void requireRound(Long logSheetId, String roundKey) {
        if (roundKey != null && !logSheetRepository.findById(logSheetId).map(sheet -> sheet.isRound(roundKey)).orElse(true)) {
            throw new IllegalArgumentException("Log sheet not found.");
        }
    }

    public Attachment upload(String attachmentId,
                             Long logSheetId,
                             Long assetId,
                             String fieldKey,
                             InputStream content,
                             Integer width,
                             Integer height,
                             Long durationMs) throws IOException {
        if (content == null) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        return upload(attachmentId, logSheetId, assetId, fieldKey,
                AttachmentStorageService.readAtMost(content, maxFileSizeBytes),
                width, height, durationMs);
    }

    /**
     * The same upload from bytes already in memory.
     *
     * <p>Kept for tests and for callers that genuinely hold the content. Prefer the stream
     * overload above from anything reading a request: by the time this is called the memory has
     * already been spent, and the size check below can only decide whether to keep it.
     */
    public Attachment upload(String attachmentId,
                             Long logSheetId,
                             Long assetId,
                             String fieldKey,
                             byte[] content,
                             Integer width,
                             Integer height,
                             Long durationMs) throws IOException {
        return upload(attachmentId, logSheetId, assetId, fieldKey, content, width, height, durationMs, row -> { });
    }

    /** @param recorded runs with the row, in the transaction that found or wrote it */
    private Attachment upload(String attachmentId, Long logSheetId, Long assetId, String fieldKey, byte[] content,
                              Integer width, Integer height, Long durationMs, Consumer<Attachment> recorded)
            throws IOException {
        if (attachmentId == null || attachmentId.isBlank()) {
            throw new IllegalArgumentException("Attachment id is required.");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        if (content.length > maxFileSizeBytes) {
            throw new IllegalArgumentException("Attachment exceeds the maximum allowed size.");
        }

        // The id becomes a file name, so it must be one already rather than be made into one.
        // Silently stripping unusable characters let two ids name a single file; see
        // {@link AttachmentIds} for what that cost.
        String canonicalId = AttachmentIds.canonicalise(attachmentId);
        return storeThenRecord(canonicalId, content, stored -> {
            Placement placement = placeOnLogSheet(attachmentId, canonicalId, logSheetId, assetId, fieldKey, content,
                    width, height, durationMs, stored);
            if (placement.row() != null) {
                recorded.accept(placement.row());
            }
            return placement;
        });
    }

    /** Bytes already in the store, under the key and type a row for them would record. */
    private record StoredBytes(String storageKey, String mimeType) {
    }

    /** What a look at the request came to: the row it ends at, or the type of the file to store for it. */
    private record Placement(Attachment row, String mimeType) {
    }

    /**
     * Stores an upload with no database connection held while the store is written (issue R-48).
     *
     * <p>{@code place} runs twice, each time in a short transaction of its own. The first time it is
     * given nothing and only decides — the file is already here, may be added, or is refused — so
     * nothing is stored for a request that would be refused. The bytes are then written with no
     * transaction open: on an object store that takes as long as the network does, and it used to
     * keep a pool connection and the round's row lock for all of it. The second time {@code place}
     * decides again from the start, because the round may have been approved, handed over or filled
     * up meanwhile, and writes the row.
     *
     * <p>When the second step refuses, or the server stops between the two, a file is left that no row
     * names. It is <b>not</b> deleted here: the same photograph sent twice at once has one key, and
     * the other request may just have recorded it. {@code AttachmentSweepService} removes it after its
     * grace period, as it always did for a rollback.
     */
    private Attachment storeThenRecord(String canonicalId, byte[] content, Function<StoredBytes, Placement> place)
            throws IOException {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Placement planned = Objects.requireNonNull(transaction.execute(status -> place.apply(null)));
        if (planned.row() != null) {
            return planned.row();
        }
        StoredBytes stored = new StoredBytes(
                storageService.store(canonicalId, content, planned.mimeType()), planned.mimeType());
        return Objects.requireNonNull(transaction.execute(status -> place.apply(stored))).row();
    }

    /** The bytes were stored as the type the field asked for then; a field changed meanwhile asks again. */
    private static void requireSameType(StoredBytes stored, String mimeType) {
        if (!stored.mimeType().equals(mimeType)) {
            throw new IllegalStateException("The field changed while its file was being uploaded.");
        }
    }

    private Placement placeOnLogSheet(String attachmentId, String canonicalId, Long logSheetId, Long assetId,
                                      String fieldKey, byte[] content, Integer width, Integer height, Long durationMs,
                                      StoredBytes stored) {
        // Looked up as sent first: a row written before ids were canonicalised may be in upper
        // case, and it must still resolve to an idempotent hit rather than a second insert that
        // would collide on the storage key.
        logSheetRepository.lockById(logSheetId);
        Optional<Attachment> existing = attachmentRepository.findById(attachmentId);
        if (existing.isEmpty() && !canonicalId.equals(attachmentId)) {
            existing = attachmentRepository.findById(canonicalId);
        }
        if (existing.isPresent()) {
            return new Placement(answerRetry(existing.get(), logSheetId, assetId, fieldKey, canonicalId), null);
        }

        Destination destination = authoriseNewFile(logSheetId, assetId, fieldKey, canonicalId);
        LogSheet sheet = destination.sheet();
        LogSheetVoidSubmission evidenceFor = destination.evidenceFor();
        MediaOwner owner = requireOwner(sheet, assetId);
        AttachmentKind kind = resolveKindForField(owner, fieldKey);
        // A signature's drawing is an IMAGE, but not under the photo ceiling: a round must never
        // become unsignable because the field's photo allowance is set low, and a re-signed field
        // keeps its earlier drawing alive in the revision history (roadmap §32).
        boolean signature = isSignatureField(owner, fieldKey);

        // Everything below is re-checked here even though the clients check it too. The client
        // checks exist to give a good message before the operator wastes a capture; these exist
        // because a client is not a trust boundary — a stale tablet, a replayed request or a
        // hand-rolled call must not be able to plant a 200 MB file or a 30th photo.
        AppSettingsService.AttachmentLimits limits = appSettingsService.getAttachmentLimits();
        enforceSizeForKind(kind, content.length);
        enforceDuration(kind, durationMs, limits);
        // The file's type is checked BEFORE the ceiling is enforced (issue B-05). `enforceCount`
        // may reclaim an unreferenced leftover — sometimes a sibling photograph whose reference
        // has not been pushed yet — and doing that for a file about to be refused cost a real
        // photo for nothing.
        String detected = AttachmentStorageService.detectMimeType(content);
        detected = AttachmentStorageService.resolveWebmType(detected, kind);
        if (detected == null) {
            throw new IllegalArgumentException("Unsupported attachment file type.");
        }
        if (!AttachmentStorageService.matchesKind(detected, kind)) {
            throw new IllegalArgumentException(
                    "Attachment type does not match the field: expected " + kind + ".");
        }

        int maxForField = signature ? SignatureValues.MAX_UPLOADS_PER_FIELD : limits.maxCountFor(kind);
        // Evidence must never take a slot from, or reclaim a file of, the round's new owner — so
        // it is counted against its own void, under the same ceiling (issue B-04 §4).
        if (evidenceFor == null) {
            enforceCount(owner, fieldKey, kind, maxForField, stored != null);
        } else {
            enforceEvidenceCount(owner, fieldKey, kind, evidenceFor, maxForField);
        }

        if (stored == null) {
            return new Placement(null, detected);
        }
        requireSameType(stored, detected);

        Attachment attachment = new Attachment();
        attachment.setId(canonicalId);
        attachment.setLogSheetId(sheet.getId());
        attachment.setAssetId(assetId);
        attachment.setFieldKey(fieldKey);
        attachment.setKind(kind);
        attachment.setMimeType(detected);
        attachment.setSizeBytes((long) content.length);
        attachment.setSha256(AttachmentStorageService.sha256Hex(content));
        attachment.setWidth(kind == AttachmentKind.IMAGE ? width : null);
        attachment.setHeight(kind == AttachmentKind.IMAGE ? height : null);
        attachment.setDurationMs(kind == AttachmentKind.IMAGE ? null : durationMs);
        attachment.setStorageKey(stored.storageKey());
        attachment.setUploadedAt(System.currentTimeMillis());
        attachment.setCreatedByUserId(SecurityUtils.currentUserId());
        attachment.setVoidSubmissionId(evidenceFor != null ? evidenceFor.getId() : null);
        return new Placement(attachmentRepository.save(attachment), detected);
    }

    /** Where a new file is going, and the void it is evidence for when the sheet has moved on. */
    private record Destination(LogSheet sheet, LogSheetVoidSubmission evidenceFor) {
    }

    /**
     * Who may add a file to this sheet. Normally whoever may write it. Otherwise — the sheet has
     * moved on since this operator finished it — only as evidence for their own void, and only a
     * file that void names (V15, roadmap §35).
     */
    private Destination authoriseNewFile(Long logSheetId, Long assetId, String fieldKey, String canonicalId) {
        try {
            return new Destination(logSheetAccessService.requireWritableLogSheet(logSheetId), null);
        } catch (AccessDeniedException denied) {
            LogSheetVoidSubmission evidenceFor =
                    voidNaming(logSheetId, assetId, fieldKey, canonicalId).orElseThrow(() -> denied);
            LogSheet sheet = logSheetRepository.findById(logSheetId).orElseThrow(() -> denied);
            // Accepted since (V79) and named by the round now: a photograph still on its way from
            // the tablet belongs to the round, not to the record of what was once refused.
            boolean accepted = evidenceFor.getAcceptedAt() != null
                    && roundNames(sheet, assetId, fieldKey, canonicalId);
            return new Destination(sheet, accepted ? null : evidenceFor);
        }
    }

    /**
     * An upload whose id is already stored.
     *
     * <p><b>The same file, sent again</b> — the row sits where the request says. Access is
     * re-checked even here, since an id alone must never be a key: writable, not merely visible,
     * because re-sending a colleague's id must not be a way to confirm it exists. The one exception
     * is the person who uploaded it: their retry learns nothing they did not send, and refusing it
     * is how a file that DID arrive — its response lost on a weak link, after which the round moved
     * to somebody else — was reported to the tablet as refused and parked there as a failure. That
     * covers a void's evidence too, whose uploader is the void's submitter by construction.
     *
     * <p><b>A different file under the same id</b> — the row sits on another sheet, asset or field
     * (issue B-10). Returning it would tell the device its photograph is stored where its reference
     * points when it is not. A caller who may add a file where they asked is answered
     * {@link AttachmentIdTakenException}, and re-mints; anybody else gets the same refusal a new
     * upload would, so the answer reveals nothing about the other row.
     */
    private Attachment answerRetry(Attachment row, Long logSheetId, Long assetId,
                                   String fieldKey, String canonicalId) {
        if (!sitsWhereAsked(row, logSheetId, assetId, fieldKey)) {
            authoriseNewFile(logSheetId, assetId, fieldKey, canonicalId);
            throw new AttachmentIdTakenException();
        }
        Long me = SecurityUtils.currentUserId();
        if (me == null || !me.equals(row.getCreatedByUserId())) {
            logSheetAccessService.requireWritableLogSheet(row.getLogSheetId());
        }
        return row;
    }

    private static boolean sitsWhereAsked(Attachment row, Long logSheetId, Long assetId, String fieldKey) {
        return Objects.equals(row.getLogSheetId(), logSheetId)
                && Objects.equals(row.getAssetId(), assetId)
                && Objects.equals(row.getFieldKey(), fieldKey);
    }

    /**
     * The caller's own void on this sheet that names this file for this owner and field — the
     * one condition under which a sheet that has moved on still accepts an upload.
     *
     * <p>Exact on purpose: the submitter, the asset (or the round, when {@code assetId} is null),
     * the field and the id must all match what the void recorded. So a departed operator can
     * deliver precisely the photographs they already declared, and nothing else — not a new file,
     * not one for another field, not one for somebody else's void.
     */
    private Optional<LogSheetVoidSubmission> voidNaming(Long logSheetId, Long assetId,
                                                        String fieldKey, String canonicalId) {
        Long me = SecurityUtils.currentUserId();
        if (me == null || logSheetId == null || fieldKey == null) {
            return Optional.empty();
        }
        return voidSubmissionRepository.findByLogSheetId(logSheetId).stream()
                .filter(v -> me.equals(v.getSubmittedByUserId()))
                .filter(v -> namesFile(v, assetId, fieldKey, canonicalId))
                .findFirst();
    }

    private boolean roundNames(LogSheet sheet, Long assetId, String fieldKey, String canonicalId) {
        return assetId == null
                ? referencesId(sheet.getSheetFormData(), fieldKey, canonicalId)
                : logSheetEntryRepository.findByLogSheetId(sheet.getId()).stream()
                        .filter(entry -> assetId.equals(entry.getAssetId()))
                        .anyMatch(entry -> referencesId(entry.getFormData(), fieldKey, canonicalId));
    }

    private static boolean namesFile(LogSheetVoidSubmission v, Long assetId, String fieldKey,
                                     String canonicalId) {
        if (assetId == null) {
            return referencesId(v.getSheetFormData(), fieldKey, canonicalId);
        }
        if (v.getPayload() == null) {
            return false;
        }
        for (Map<String, Object> row : v.getPayload()) {
            Object rowAsset = row.get("assetId");
            if (rowAsset == null || !String.valueOf(assetId).equals(String.valueOf(rowAsset).trim())) {
                continue;
            }
            if (row.get("formData") instanceof Map<?, ?> formData) {
                Map<String, Object> typed = new LinkedHashMap<>();
                formData.forEach((k, val) -> typed.put(String.valueOf(k), val));
                if (referencesId(typed, fieldKey, canonicalId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean referencesId(Map<String, Object> formData, String fieldKey, String canonicalId) {
        if (formData == null) {
            return false;
        }
        List<String> ids = AttachmentReferences.extract(formData).get(fieldKey);
        return ids != null && ids.stream()
                .filter(Objects::nonNull)
                .map(AttachmentIds::canonicalise)
                .anyMatch(canonicalId::equals);
    }


    private void enforceSizeForKind(AttachmentKind kind, int length) {
        long cap = switch (kind) {
            case IMAGE -> maxImageBytes;
            case AUDIO -> maxAudioBytes;
            case VIDEO -> maxVideoBytes;
        };
        if (length > cap) {
            throw new IllegalArgumentException(
                    "حجم فایل بیش از حد مجاز برای این نوع پیوست است (حداکثر "
                            + (cap / (1024 * 1024)) + " مگابایت).");
        }
    }

    /**
     * Rejects a clip longer than the configured ceiling.
     *
     * <p>A missing duration is accepted rather than rejected: not every container lets a client
     * measure it reliably, and refusing an otherwise valid recording because its metadata was
     * absent would lose real evidence. The byte cap above is the backstop for that case — a
     * clip long enough to matter is also large enough to trip it.
     */
    private void enforceDuration(AttachmentKind kind, Long durationMs,
                                 AppSettingsService.AttachmentLimits limits) {
        Long cap = limits.maxDurationMsFor(kind);
        if (cap == null || durationMs == null) {
            return;
        }
        // One second of slack: browsers report a duration a few ms past a clean stop.
        if (durationMs > cap + 1000L) {
            throw new IllegalArgumentException(
                    "مدت این فایل بیش از حد مجاز است (حداکثر " + (cap / 1000) + " ثانیه).");
        }
    }

    /**
     * Rejects an upload that would exceed the per-field count for its kind, reclaiming a
     * leftover first if that is what is standing in the way.
     *
     * <p>Counted per (sheet, asset, field, kind) — the unit an operator actually experiences.
     * Only the same kind counts: an audio note must not consume a photo slot on a field that
     * somehow accepts both.
     *
     * References and bytes can arrive in either order. Preserve displaced bytes in a
     * bounded reserve of one additional field allowance until the sweep rechecks the owner.
     *
     * @param reclaim false only asks whether there is room: nothing is marked before the new file
     *                is safely stored
     */
    private void enforceCount(MediaOwner owner, String fieldKey, AttachmentKind kind, int max, boolean reclaim) {
        List<Attachment> rows = attachmentsFor(owner, fieldKey).stream()
                .filter(a -> a.getKind() == kind).toList();
        if (rows.size() < max) return;
        // A reading a supervisor set aside (V87) keeps its photographs, and they take no slot: the
        // next operator must be able to photograph the same equipment again.
        Set<String> aside = setAsideIds(owner, fieldKey);
        rows = rows.stream().filter(a -> !aside.contains(storedId(a.getId()))).toList();
        if (rows.size() < max) return;

        Set<String> protectedIds = protectedAttachmentIds(owner, fieldKey);
        List<Attachment> active = new ArrayList<>();
        for (Attachment row : rows) {
            boolean named = protectedIds.contains(storedId(row.getId()));
            if (named && reclaim) row.setReclaimedAt(null);
            if (named || row.getReclaimedAt() == null) active.add(row);
        }
        int needed = active.size() + 1 - max;
        if (needed <= 0) return;
        List<Attachment> candidates = active.stream()
                .filter(a -> !protectedIds.contains(storedId(a.getId())))
                .sorted(Comparator.comparing(Attachment::getUploadedAt).thenComparing(Attachment::getId))
                .limit(needed).toList();
        if (candidates.size() < needed || rows.size() + 1L > 2L * max) {
            throw new IllegalStateException(
                    "تعداد پیوست این فیلد به حد مجاز رسیده است (حداکثر " + max + ").");
        }
        if (!reclaim) return;
        long now = System.currentTimeMillis();
        candidates.forEach(row -> row.setReclaimedAt(now));
    }

    /** Recheck inside the same owner locks used for uploads and reference edits. */
    @Transactional
    public void reviewExpiredAttachment(Long sheetId, String id, long cutoff) {
        LogSheet sheet = logSheetRepository.lockById(sheetId).orElse(null);
        Attachment row = attachmentRepository.findById(id).orElse(null);
        if (sheet == null || row == null || !sheetId.equals(row.getLogSheetId()) || !row.isLive()
                || row.getReclaimedAt() == null || row.getReclaimedAt() > cutoff) return;
        LogSheetEntry entry = row.getAssetId() == null ? null : logSheetEntryRepository
                .lockByLogSheetIdAndAssetId(sheetId, row.getAssetId()).orElseThrow();
        MediaOwner owner = new MediaOwner(sheetId, row.getAssetId(), entry,
                entry == null ? sheet.getSheetFormData() : entry.getFormData(), List.of());
        Set<String> protectedIds = protectedAttachmentIds(owner, row.getFieldKey());
        if (protectedIds.contains(storedId(id))) {
            row.setReclaimedAt(null);
        } else {
            attachmentRepository.delete(row);
            deleteFileAfterCommit(row.getStorageKey());
        }
    }

    /**
     * Removes a stored file only once the transaction that removed its row has committed
     * (issue B-05).
     *
     * <p>The row delete is transactional and the file delete is not. Deleting the file inline
     * meant a rollback later in the same transaction — a refused upload, a failure in
     * {@code deleteFromWebFill}'s adoption step, a failed commit — brought the row back and left
     * it pointing at nothing: every reader then said «Attachment file is missing from storage»,
     * and the photograph was gone. After commit, a crash between the commit and the delete leaves
     * an orphan file instead, which {@code AttachmentSweepService} already collects — the safe
     * direction. Outside a transaction (a caller that has none) the file goes at once, as before.
     */
    private void deleteFileAfterCommit(String storageKey) {
        if (storageKey == null) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            storageService.delete(storageKey);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                storageService.delete(storageKey);
            }
        });
    }

    /**
     * Every attachment id on this entry that some reading still points at.
     *
     * <p>Three sources, and each is a place a reviewer can open the file from: the entry's own
     * {@code form_data}, its revisions (the «مقادیر پیشین» panel), and the sheet's void
     * submissions (a refused payload, kept so a supervisor can see what arrived).
     */
    private Set<String> protectedAttachmentIds(MediaOwner owner, String fieldKey) {
        Set<String> out = new LinkedHashSet<>(referencedIds(owner, fieldKey));
        if (owner.isSheetLevel()) {
            // The round-level history, which is this owner's own: a correction's superseded
            // answers may still name a photo, and reclaiming it would leave the history
            // pointing at a file that no longer exists.
            sheetRevisionRepository.findByLogSheetIdOrderByIdAsc(owner.logSheetId())
                    .forEach(rev -> collectIds(rev.getFormData(), fieldKey, out));
        } else {
            revisionRepository.findByLogSheetEntryIdOrderByIdAsc(owner.entry().getId())
                    .forEach(rev -> collectIds(rev.getFormData(), fieldKey, out));
        }
        // Void submissions are per sheet either way: a refused payload is kept so a supervisor
        // can see what arrived, and it may name media of either owner — the per-asset readings in
        // `payload`, and the round's own answers in `sheet_form_data` (V14). Reading only the
        // first left a photo the departed operator attached to a round question unprotected,
        // reclaimable as a leftover the moment that field was full.
        voidSubmissionRepository.findByLogSheetId(owner.logSheetId())
                .forEach(sub -> {
                    if (sub.getPayload() != null) {
                        sub.getPayload().forEach(row -> collectIds(row, fieldKey, out));
                    }
                    collectIds(sub.getSheetFormData(), fieldKey, out);
                });
        return out;
    }

    /**
     * The ordinary per-field ceiling, applied <b>within one void's evidence</b> (issue B-04 §4).
     *
     * <p>Before it, evidence skipped the ceiling entirely: a void authorises uploads for the ids
     * it names, and the caller chose how many ids that was — so one void could plant any number
     * of files onto the attachment volume. Refused as a 400, not a 409: the void's list of files
     * never changes, so the same file would be refused on every pass and the device should park
     * it rather than retry it. No leftover is reclaimed here; evidence is never tidied.
     */
    private void enforceEvidenceCount(MediaOwner owner, String fieldKey, AttachmentKind kind,
                                      LogSheetVoidSubmission evidenceFor, int max) {
        long alreadyStored = rowsFor(owner, fieldKey).stream()
                .filter(a -> evidenceFor.getId().equals(a.getVoidSubmissionId()))
                .filter(a -> a.getKind() == kind)
                .count();
        if (alreadyStored + 1 > max) {
            throw new IllegalArgumentException(
                    "تعداد پیوست‌های مدرک این فیلد از حد مجاز بیشتر است (حداکثر " + max + ").");
        }
    }

    /** The rows this owner holds for one field — the live round's only, never a void's evidence. */
    private List<Attachment> attachmentsFor(MediaOwner owner, String fieldKey) {
        return rowsFor(owner, fieldKey).stream().filter(Attachment::isLive).toList();
    }

    /** Every row for one field of one owner — live media and void evidence alike. */
    private List<Attachment> rowsFor(MediaOwner owner, String fieldKey) {
        return owner.isSheetLevel()
                ? attachmentRepository.findByLogSheetIdAndFieldKeyAndAssetIdIsNull(owner.logSheetId(), fieldKey)
                : attachmentRepository.findByLogSheetIdAndAssetIdAndFieldKey(
                        owner.logSheetId(), owner.assetId(), fieldKey);
    }

    // Historical identifiers are compared in memory only. New upload filenames require a UUID.
    private static String storedId(String value) {
        return value.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * The files that belong to the live round, out of {@code rows} of one sheet.
     *
     * <p>Two kinds of row are not the round's. A void's evidence (V15) is marked as such. The
     * second is not marked: a photo its uploader sent while still holding the round, whose
     * reading then reached the server only as <b>kept</b> work — refused after the deadline, or
     * superseded — and so names it from a {@code log_sheet_void_submissions} row and nowhere in
     * the round. It is a live row of the sheet, but no reading of the round chose it. Once the
     * round is extended for that operator their re-send names it and it is the round's again;
     * if the round is handed to somebody else instead, it must never surface as theirs — not in
     * the bundle, not in the integration record, and above all not adopted into their reading by
     * the web fill page (see {@link #adoptIntoFieldReference}). Its bytes stay: the void names it,
     * so it is protected from reclaiming like any reference.
     */
    @Transactional(readOnly = true)
    public List<Attachment> liveRoundFiles(LogSheet sheet, List<Attachment> rows,
                                           java.util.Collection<LogSheetEntry> entries) {
        Set<String> kept = keptWorkIds(sheet.getId());
        if (kept.isEmpty()) {
            return rows.stream().filter(Attachment::isLive).toList();
        }
        Set<String> named = new java.util.HashSet<>();
        entries.forEach(e -> collectIds(e.getFormData(), null, named));
        collectIds(sheet.getSheetFormData(), null, named);
        return rows.stream()
                .filter(Attachment::isLive)
                .filter(a -> !kept.contains(storedId(a.getId())) || named.contains(storedId(a.getId())))
                .toList();
    }

    /**
     * Gives each file of a round to the submission that names it, after a supervisor accepted one
     * kept submission over another (V79). A file the round names now is the round's; a file only
     * the replaced submission names goes with that copy, so it takes no slot of the round and is
     * still shown and protected there. No file is removed.
     *
     * @param displaced the copy of the submission that was replaced, or null when there was none
     */
    @Transactional
    public void exchangeKeptFiles(LogSheet sheet, java.util.Collection<LogSheetEntry> entries,
                                  LogSheetVoidSubmission displaced) {
        Set<String> live = new java.util.HashSet<>();
        entries.forEach(e -> collectIds(e.getFormData(), null, live));
        collectIds(sheet.getSheetFormData(), null, live);
        Set<String> replaced = new java.util.HashSet<>();
        if (displaced != null) {
            displaced.getPayload().forEach(row -> collectIds(row, null, replaced));
            collectIds(displaced.getSheetFormData(), null, replaced);
        }
        for (Attachment file : attachmentRepository.findByLogSheetIdOrderByUploadedAtAsc(sheet.getId())) {
            String id = storedId(file.getId());
            if (live.contains(id)) {
                file.setVoidSubmissionId(null);
                file.setReclaimedAt(null);
            } else if (file.isLive() && replaced.contains(id)) {
                file.setVoidSubmissionId(displaced.getId());
            }
        }
    }

    /** The files only a set-aside reading of this asset names (V87); one its row names again is not among them. */
    private Set<String> setAsideIds(MediaOwner owner, String fieldKey) {
        Set<String> out = new LinkedHashSet<>();
        if (!owner.isSheetLevel()) {
            revisionRepository.findSetAsideOfEntry(owner.entry().getId())
                    .forEach(rev -> collectIds(rev.getFormData(), fieldKey, out));
            out.removeAll(referencedIds(owner, fieldKey));
        }
        return out;
    }

    /**
     * Every attachment id the kept work on one sheet names, canonicalised: refused submissions, and
     * the readings a supervisor's decision took off their asset (V87).
     */
    private Set<String> keptWorkIds(Long sheetId) {
        Set<String> out = new LinkedHashSet<>();
        revisionRepository.findSetAsideOnSheet(sheetId).forEach(rev -> collectIds(rev.getFormData(), null, out));
        voidSubmissionRepository.findByLogSheetId(sheetId).forEach(sub -> {
            if (sub.getPayload() != null) {
                sub.getPayload().forEach(row -> collectIds(row, null, out));
            }
            collectIds(sub.getSheetFormData(), null, out);
        });
        return out;
    }

    /** Every attachment id anywhere in one form-data-shaped map, canonicalised. */
    private static void collectIds(Map<String, Object> data, String fieldKey, Set<String> into) {
        if (data == null) return;
        // Legacy snapshots may store a single ID directly in the known media field.
        AttachmentReferences.idsOf(data.get(fieldKey)).forEach(id -> into.add(storedId(id)));
        AttachmentReferences.extract(data).values()
                .forEach(ids -> ids.forEach(id -> {
                    if (id != null && !id.isBlank()) into.add(storedId(id));
                }));
        // A void submission payload is one whole entry, so its readings sit under `formData`.
        Object nested = data.get("formData");
        if (nested instanceof Map<?, ?> map) {
            Map<String, Object> typed = new LinkedHashMap<>();
            map.forEach((k, v) -> typed.put(String.valueOf(k), v));
            collectIds(typed, fieldKey, into);
        }
    }

    /**
     * The ids this entry's {@code form_data} currently points at for one field.
     *
     * <p>Canonicalised, because a reference minted before ids were canonicalised may differ in
     * case from the row it names, and one file must not hold two slots.
     */
    private static Set<String> referencedIds(MediaOwner owner, String fieldKey) {
        List<String> ids = AttachmentReferences.idsOf(
                owner.formData() == null ? null : owner.formData().get(fieldKey));
        Set<String> out = new LinkedHashSet<>();
        for (String id : ids) {
            if (id != null && !id.isBlank()) {
                out.add(storedId(id));
            }
        }
        return out;
    }

    /**
     * Metadata plus the file to stream, refused unless the caller may see the owning sheet.
     * The bytes are not read here (issue B-15): a 20 MB video used to be held whole in heap per
     * viewer, and a {@code byte[]} body cannot answer a {@code Range} request.
     *
     * <p>No transaction of its own: asking the store whether the file is there is a request over the
     * network when the store is a bucket, and must not hold a connection (issue R-48).
     */
    public DownloadedAttachment download(String attachmentId) throws IOException {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException("Attachment not found."));
        requireAttachmentReadable(attachment);
        return openStored(attachment);
    }

    private void requireAttachmentReadable(Attachment attachment) {
        if (attachment.getVerificationCheckId() != null) {
            requireVerificationFileReadable(attachment);
            return;
        }
        if (attachment.getFormSubmissionId() != null) {
            formAccessService.requireVisible(SecurityUtils.currentUserId(), attachment.getFormSubmissionId());
            return;
        }
        logSheetAccessService.requireVisibleLogSheet(attachment.getLogSheetId());
    }

    /**
     * Deletes an attachment and its file.
     *
     * <p>Row first, then the file. If the file delete fails the row is already gone and a
     * sweep can reclaim the bytes later; the reverse order would leave a row pointing at
     * nothing, which every reader would have to defend against.
     *
     * <h2>An approved round's evidence is frozen</h2>
     *
     * <p>Readings on a closed round are refused by {@code requireOpenSheetForWeb}, which rejects
     * every terminal status. Attachments were checked only for <em>visibility</em> — "may you see
     * this sheet" — and never for whether the round was still open, so on one APPROVED sheet the
     * panel refused a reading with «این لاگ‌شیت تکمیل شده است» and accepted the removal of a
     * photograph in the same breath. A supervisor's sign-off could be quietly emptied of the
     * evidence it was given for, with the approval left standing.
     *
     * <p>Only {@code APPROVED} is refused, and only for <b>deletion</b>:
     *
     * <ul>
     *   <li><b>SUBMITTED stays open to deletion.</b> A delivered round is still under review, and
     *       correcting it before sign-off is the workflow {@code reopen} exists for. Freezing it
     *       here would break that, and nothing has been signed yet.</li>
     *   <li><b>Uploads stay allowed on every status.</b> A tablet that was offline when the round
     *       was approved still holds photographs taken during it, and the server cannot tell one
     *       of those from a picture taken this minute — the device's capture time is never sent.
     *       Refusing would lose real evidence to protect a record from an addition; the ceiling
     *       still applies, and this is the same trade `removeAttachment` makes on the client.</li>
     *   <li><b>The withdrawal is the way out.</b> {@code unapprove} is a recorded act with its own
     *       permission, so removing evidence from a reviewed round remains possible and leaves a
     *       trace of who reopened the question.</li>
     * </ul>
     *
     * <p>{@link IllegalStateException} on purpose: the API chain maps it to <b>409</b>, which the
     * tablet's delete queue treats as "not now" rather than "gone" — see
     * {@code drainPendingDeletes}, which skips the row and carries on instead of wedging behind
     * it.
     */
    @Transactional
    public boolean delete(String attachmentId) {
        // Idempotent: deleting something that is not there IS the requested end state, and this
        // is the only sane answer for a queue that retries.
        //
        // It used to throw, which the handler turned into 400. The tablet's delete queue treats
        // 404 as "already gone, done" and everything else as "leave it queued and stop the
        // pass" — so a row the server had never heard of wedged the whole queue on every future
        // pass, and every deletion behind it with it. A deletion that cannot drain leaves the
        // server's copy counting against the field's ceiling, which is the dead end
        // `enforceCount` documents.
        Optional<Attachment> found = attachmentRepository.findById(attachmentId);
        if (found.isEmpty()) {
            return false;
        }
        Attachment attachment = found.get();
        if (attachment.getVerificationCheckId() != null) {
            return deleteVerificationFile(attachment);
        }
        if (attachment.getFormSubmissionId() != null) {
            return deleteFormAttachment(attachment);
        }
        // Locked first: an approval that lands meanwhile must freeze this photograph, and the web
        // form's reference is rewritten from the row read here.
        logSheetRepository.lockById(attachment.getLogSheetId());
        LogSheet sheet = logSheetAccessService.requireWritableLogSheet(attachment.getLogSheetId());
        // A void's evidence is not the round's to tidy: it is what the review page shows a
        // supervisor about work that was refused, and the round's owner is not its author.
        if (!attachment.isLive()) {
            throw new IllegalStateException(FaMessages.attachmentIsVoidEvidence());
        }
        if (sheet.getStatus() == LogSheetStatus.APPROVED) {
            throw new IllegalStateException(FaMessages.attachmentFrozenByApproval());
        }

        attachmentRepository.delete(attachment);
        deleteFileAfterCommit(attachment.getStorageKey());
        return true;
    }

    // ------------------------------------------------------------------ stage photographs (V75)

    /**
     * A stage photograph is the uploader's own until a use claims it, and then the filing's: whoever
     * may see the filing may see it. A row of this kind has no log sheet and no filing of its own.
     */
    private void requireVerificationFileReadable(Attachment attachment) {
        Long userId = SecurityUtils.currentUserId();
        if (Objects.equals(userId, attachment.getCreatedByUserId())) {
            return;
        }
        Long filingId = verificationCheckRepository.findById(attachment.getVerificationCheckId())
                .map(com.hnp.backendofflinefirst.entity.FormVerificationCheck::getFormSubmissionId)
                .orElse(null);
        if (attachment.getVerificationUseId() == null || filingId == null) {
            throw new org.springframework.security.access.AccessDeniedException("Access to this attachment is not allowed.");
        }
        formAccessService.requireVisible(userId, filingId);
    }

    /**
     * The uploader may withdraw a stage photograph no use has claimed yet (a retake). One a use
     * claimed is that use's evidence and is never deleted here.
     */
    private boolean deleteVerificationFile(Attachment attachment) {
        if (attachment.getVerificationUseId() != null
                || !Objects.equals(SecurityUtils.currentUserId(), attachment.getCreatedByUserId())) {
            throw new IllegalStateException("A stage photograph recorded with a use cannot be deleted.");
        }
        attachmentRepository.delete(attachment);
        deleteFileAfterCommit(attachment.getStorageKey());
        return true;
    }

    /**
     * Where a stage photograph goes, decided by {@code FormVerificationService}: the lookup's stage and
     * field, and whether that field already holds as many unclaimed photographs as it may.
     */
    public record VerificationSlot(String stage, String fieldKey, AttachmentKind kind, boolean full) {
    }

    /**
     * Stores a photograph for one stage field of one lookup. {@code slot} decides that the lookup, the
     * filing and the field allow it; it runs before the bytes are read and again, under the lookup's
     * lock, when the row is written — so two photographs sent at once cannot both take the last place
     * (issue R-55).
     */
    public Attachment storeVerificationFile(String attachmentId, Long checkId, InputStream content, Integer width,
                                            Integer height, Long userId, Supplier<VerificationSlot> slot)
            throws IOException {
        if (attachmentId == null || attachmentId.isBlank()) {
            throw new IllegalArgumentException("Attachment id is required.");
        }
        if (content == null) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        String canonicalId = AttachmentIds.canonicalise(attachmentId);
        Attachment already = new TransactionTemplate(transactionManager).execute(
                status -> verificationFileOf(canonicalId, checkId, userId, slot.get()));
        if (already != null) {
            return already;
        }
        byte[] bytes = AttachmentStorageService.readAtMost(content, maxFileSizeBytes);
        if (bytes.length == 0) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        return storeThenRecord(canonicalId, bytes, stored ->
                placeOnVerification(canonicalId, checkId, slot.get(), bytes, width, height, userId, stored));
    }

    /** The stored row of a photograph sent again, or null when it is new and there is room for it. */
    private Attachment verificationFileOf(String canonicalId, Long checkId, Long userId, VerificationSlot slot) {
        if (slot.kind() == null) {
            throw new IllegalArgumentException("Attachment kind is required.");
        }
        Optional<Attachment> existing = attachmentRepository.findById(canonicalId);
        if (existing.isPresent()) {
            Attachment row = existing.get();
            if (Objects.equals(row.getVerificationCheckId(), checkId) && Objects.equals(row.getVerificationStage(), slot.stage())
                    && Objects.equals(row.getFieldKey(), slot.fieldKey()) && Objects.equals(row.getCreatedByUserId(), userId)) {
                return row;
            }
            throw new AttachmentIdTakenException();
        }
        if (slot.full()) {
            throw new IllegalStateException("Attachment count limit reached for this field.");
        }
        return null;
    }

    private Placement placeOnVerification(String canonicalId, Long checkId, VerificationSlot slot, byte[] bytes,
                                          Integer width, Integer height, Long userId, StoredBytes stored) {
        Attachment already = verificationFileOf(canonicalId, checkId, userId, slot);
        if (already != null) {
            return new Placement(already, null);
        }
        AttachmentKind kind = slot.kind();
        enforceSizeForKind(kind, bytes.length);
        // A tablet records sound and video as WebM, whose container is the same for both.
        String detected = AttachmentStorageService.resolveWebmType(AttachmentStorageService.detectMimeType(bytes), kind);
        if (detected == null || !AttachmentStorageService.matchesKind(detected, kind)) {
            throw new IllegalArgumentException("Attachment type does not match the field: expected " + kind + ".");
        }
        if (stored == null) {
            return new Placement(null, detected);
        }
        requireSameType(stored, detected);
        Attachment row = new Attachment();
        row.setId(canonicalId);
        row.setVerificationCheckId(checkId);
        row.setVerificationStage(slot.stage());
        row.setFieldKey(slot.fieldKey());
        row.setKind(kind);
        row.setMimeType(detected);
        row.setSizeBytes((long) bytes.length);
        row.setSha256(AttachmentStorageService.sha256Hex(bytes));
        row.setWidth(kind == AttachmentKind.IMAGE ? width : null);
        row.setHeight(kind == AttachmentKind.IMAGE ? height : null);
        row.setStorageKey(stored.storageKey());
        row.setUploadedAt(System.currentTimeMillis());
        row.setCreatedByUserId(userId);
        return new Placement(attachmentRepository.save(row), detected);
    }

    /** The bytes of a row the caller has already authorised, streamed. */
    public DownloadedAttachment openStored(Attachment row) throws IOException {
        if (!storageService.exists(row.getStorageKey())) {
            // Row without bytes: recoverable only by re-upload, so say so rather than 500.
            throw new IllegalStateException("Attachment file is missing from storage.");
        }
        return new DownloadedAttachment(row, storageService.resource(row.getStorageKey()));
    }

    /**
     * Removes stage photographs no use claimed, uploaded before the cutoff (the nightly sweep's
     * first step). A page at a time; returns how many went.
     */
    @Transactional
    public int purgeUnclaimedVerificationFiles(long cutoff, int limit) {
        List<String> ids = attachmentRepository.unclaimedVerificationFiles(cutoff,
                org.springframework.data.domain.PageRequest.of(0, Math.max(1, limit)));
        int removed = 0;
        for (Attachment row : attachmentRepository.findAllById(ids)) {
            if (row.getVerificationUseId() != null) continue;
            attachmentRepository.delete(row);
            deleteFileAfterCommit(row.getStorageKey());
            removed++;
        }
        return removed;
    }

    /** A queued form removal can only address a file on the specified form and field. */
    @Transactional
    public void deleteFormFile(Long submissionId, String fieldKey, String attachmentId) {
        deleteFormFile(submissionId, fieldKey, attachmentId, null);
    }

    @Transactional
    public void deleteFormFile(Long submissionId, String fieldKey, String attachmentId, Long expectedUpdatedAt) {
        if (!attachmentRepository.existsByIdAndFormSubmissionIdAndFieldKey(attachmentId, submissionId, fieldKey)) return;
        FormSubmission submission = formAccessService.requireVisibleForUpdate(SecurityUtils.currentUserId(), submissionId);
        var found = attachmentRepository.findById(attachmentId);
        if (found.isEmpty()) return;
        Attachment file = found.get();
        if (!submissionId.equals(file.getFormSubmissionId()) || !fieldKey.equals(file.getFieldKey())) return;
        if (expectedUpdatedAt != null && !expectedUpdatedAt.equals(submission.getUpdatedAt())) {
            throw new IllegalStateException("The form has changed since it was opened. Review the latest server answers.");
        }
        deleteFormAttachment(file, submission);
    }

    private boolean deleteFormAttachment(Attachment attachment) {
        FormSubmission submission = formAccessService.requireVisibleForUpdate(
                SecurityUtils.currentUserId(), attachment.getFormSubmissionId());
        return deleteFormAttachment(attachment, submission);
    }

    private boolean deleteFormAttachment(Attachment attachment, FormSubmission submission) {
        formAccessService.assertCanEditDraft(SecurityUtils.currentUserId(), submission);
        attachmentRepository.delete(attachment);
        deleteFileAfterCommit(attachment.getStorageKey());
        return true;
    }

    /**
     * Upload media for an ad-hoc form submission (V29). Owner is {@code form_submission_id}.
     *
     * <p>A draft accepts a new file from whoever may edit it. A {@code SUBMITTED} or
     * {@code APPROVED} filing accepts a file only from its author, and only when
     * {@code form_data} already names that id on this field — the bytes of a capture the
     * submit already declared, arriving after the status moved. A new id, another field,
     * another person, and {@code VOIDED} are refused with the same error as an answer edit.
     * Deletion stays draft-only. Log-sheet upload is {@link #upload}; this method is not on
     * that path and must not grow a rule into it.
     */
    public Attachment uploadForFormSubmission(String attachmentId,
                                              Long formSubmissionId,
                                              String fieldKey,
                                              InputStream content,
                                              Integer width,
                                              Integer height,
                                              Long durationMs) throws IOException {
        if (content == null) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        return uploadForFormSubmission(attachmentId, formSubmissionId, fieldKey, content,
                width, height, durationMs, null, null);
    }

    public Attachment uploadForFormSubmission(String attachmentId,
                                              Long formSubmissionId,
                                              String fieldKey,
                                              InputStream content,
                                              Integer width,
                                              Integer height,
                                              Long durationMs,
                                              String lineRowId,
                                              String lineColumnKey) throws IOException {
        if (content == null) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        return uploadForFormSubmission(attachmentId, formSubmissionId, fieldKey,
                AttachmentStorageService.readAtMost(content, maxFileSizeBytes),
                width, height, durationMs, lineRowId, lineColumnKey);
    }

    public Attachment uploadForFormSubmission(String attachmentId,
                                              Long formSubmissionId,
                                              String fieldKey,
                                              byte[] content,
                                              Integer width,
                                              Integer height,
                                              Long durationMs) throws IOException {
        return uploadForFormSubmission(attachmentId, formSubmissionId, fieldKey, content,
                width, height, durationMs, null, null);
    }

    public Attachment uploadForFormSubmission(String attachmentId,
                                              Long formSubmissionId,
                                              String fieldKey,
                                              byte[] content,
                                              Integer width,
                                              Integer height,
                                              Long durationMs,
                                              String lineRowId,
                                              String lineColumnKey) throws IOException {
        if (attachmentId == null || attachmentId.isBlank()) {
            throw new IllegalArgumentException("Attachment id is required.");
        }
        if (formSubmissionId == null) {
            throw new IllegalArgumentException("formSubmissionId is required.");
        }
        if (fieldKey == null || fieldKey.isBlank()) {
            throw new IllegalArgumentException("fieldKey is required.");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        if (content.length > maxFileSizeBytes) {
            throw new IllegalArgumentException("Attachment exceeds the maximum allowed size.");
        }

        String canonicalId = AttachmentIds.canonicalise(attachmentId);
        Long userId = SecurityUtils.currentUserId();
        return storeThenRecord(canonicalId, content, stored -> placeOnForm(attachmentId, canonicalId, userId,
                formSubmissionId, fieldKey, content, width, height, durationMs, blankToNull(lineRowId),
                blankToNull(lineColumnKey), stored));
    }

    private Placement placeOnForm(String attachmentId, String canonicalId, Long userId, Long formSubmissionId,
                                  String fieldKey, byte[] content, Integer width, Integer height, Long durationMs,
                                  String rowId, String columnKey, StoredBytes stored) {
        FormSubmission submission = formAccessService.requireVisibleForUpdate(userId, formSubmissionId);
        Optional<Attachment> existing = attachmentRepository.findById(attachmentId);
        if (existing.isEmpty() && !canonicalId.equals(attachmentId)) {
            existing = attachmentRepository.findById(canonicalId);
        }
        if (existing.isPresent()) {
            Attachment row = existing.get();
            if (Objects.equals(row.getFormSubmissionId(), formSubmissionId)
                    && Objects.equals(row.getFieldKey(), fieldKey)) {
                return new Placement(row, null);
            }
            throw new AttachmentIdTakenException();
        }

        authoriseFormAttachment(userId, submission, fieldKey, canonicalId, rowId, columnKey);

        List<FieldDefinition> fields = formFieldService.resolveForSubmission(submission);
        FieldDefinition field = fields.stream()
                .filter(f -> fieldKey.equals(f.getKey()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unknown field key for this form submission: " + fieldKey));
        AttachmentKind kind = lineKind(submission, field, rowId, columnKey);

        AppSettingsService.AttachmentLimits limits = appSettingsService.getAttachmentLimits();
        enforceSizeForKind(kind, content.length);
        enforceDuration(kind, durationMs, limits);
        String detected = AttachmentStorageService.detectMimeType(content);
        detected = AttachmentStorageService.resolveWebmType(detected, kind);
        if (detected == null) {
            throw new IllegalArgumentException("Unsupported attachment file type.");
        }
        if (!AttachmentStorageService.matchesKind(detected, kind)) {
            throw new IllegalArgumentException(
                    "Attachment type does not match the field: expected " + kind + ".");
        }

        List<Attachment> existingForField = rowId == null
                ? attachmentRepository.findByFormSubmissionIdAndFieldKey(formSubmissionId, fieldKey)
                : attachmentRepository.findByFormSubmissionIdAndFieldKeyAndLineRowIdAndLineColumnKey(
                        formSubmissionId, fieldKey, rowId, columnKey);
        long sameKind = existingForField.stream().filter(a -> a.getKind() == kind).count();
        if (sameKind >= limits.maxCountFor(kind)) {
            throw new IllegalStateException("Attachment count limit reached for this field.");
        }

        if (stored == null) {
            return new Placement(null, detected);
        }
        requireSameType(stored, detected);
        Attachment attachment = new Attachment();
        attachment.setId(canonicalId);
        attachment.setFormSubmissionId(formSubmissionId);
        attachment.setLogSheetId(null);
        attachment.setAssetId(null);
        attachment.setFieldKey(fieldKey);
        attachment.setLineRowId(rowId);
        attachment.setLineColumnKey(columnKey);
        attachment.setKind(kind);
        attachment.setMimeType(detected);
        attachment.setSizeBytes((long) content.length);
        attachment.setSha256(AttachmentStorageService.sha256Hex(content));
        attachment.setWidth(kind == AttachmentKind.IMAGE ? width : null);
        attachment.setHeight(kind == AttachmentKind.IMAGE ? height : null);
        attachment.setDurationMs(kind == AttachmentKind.IMAGE ? null : durationMs);
        attachment.setStorageKey(stored.storageKey());
        attachment.setUploadedAt(System.currentTimeMillis());
        attachment.setCreatedByUserId(userId);
        return new Placement(attachmentRepository.save(attachment), detected);
    }

    /**
     * Who may add a file to this form filing.
     *
     * <p>Drafts stay on {@link FormAccessService#assertCanEditDraft} (author, or a subject-unit
     * supervisor after reopen). A finished filing admits only the author's own already-declared
     * media: {@code SUBMITTED} and {@code APPROVED}, because a log sheet still accepts an upload
     * after approval, and the form rule is the narrower one — the id must already sit in
     * {@code form_data} for this field. {@code VOIDED} admits nothing.
     *
     * <p>Log sheets decide this in {@link #authoriseNewFile}. This method is called only from
     * {@link #uploadForFormSubmission}.
     */
    private void authoriseFormAttachment(Long userId, FormSubmission submission,
                                         String fieldKey, String canonicalId,
                                         String lineRowId, String lineColumnKey) {
        if (submission.getStatus() == FormSubmissionStatus.DRAFT) {
            formAccessService.assertCanEditDraft(userId, submission);
            return;
        }
        boolean named = lineRowId == null
                ? referencesId(submission.getFormData(), fieldKey, canonicalId)
                : lineNamesFile(submission.getFormData(), fieldKey, lineRowId, lineColumnKey, canonicalId);
        boolean delivered = submission.getStatus() == FormSubmissionStatus.SUBMITTED
                || submission.getStatus() == FormSubmissionStatus.APPROVED;
        if (delivered
                && userId != null
                && userId.equals(submission.getReportedByUserId())
                && named) {
            return;
        }
        throw new IllegalStateException("Submitted form cannot be edited.");
    }

    private static AttachmentKind lineKind(FormSubmission submission, FieldDefinition field,
                                           String lineRowId, String lineColumnKey) {
        if (lineRowId == null && lineColumnKey == null) {
            AttachmentKind kind = AttachmentKind.forFieldDataType(field.getDataType());
            if (kind == null) {
                throw new IllegalArgumentException("Field does not accept media: " + field.getKey());
            }
            return kind;
        }
        if (!LineGroups.isLines(field.getDataType()) || lineRowId == null || lineColumnKey == null) {
            throw new IllegalArgumentException("Line media needs a row and a column.");
        }
        LineGroups.Column column = LineGroups.column(field.getValidation(), lineColumnKey);
        if (column == null || column.followsParameter()) {
            Object rows = submission.getFormData() == null ? null : submission.getFormData().get(field.getKey());
            AttachmentKind reading = LineGroups.readingMediaKind(
                    field.getValidation(), rows, lineRowId, lineColumnKey);
            if (reading != null) {
                return reading;
            }
            if (column == null) {
                throw new IllegalArgumentException("Line group has no such column: " + lineColumnKey);
            }
        }
        AttachmentKind kind = AttachmentKind.forFieldDataType(column.dataType());
        if (kind == null) {
            throw new IllegalArgumentException("Field does not accept media: " + lineColumnKey);
        }
        return kind;
    }

    private static boolean lineNamesFile(Map<String, Object> formData, String fieldKey, String lineRowId,
                                        String lineColumnKey, String canonicalId) {
        List<Map<String, Object>> rows = LineGroups.parseRows(formData == null ? null : formData.get(fieldKey));
        if (rows == null) {
            return false;
        }
        for (Map<String, Object> row : rows) {
            if (lineRowId.equals(String.valueOf(row.get(LineGroups.ROW_ID)))
                    && AttachmentReferences.idsOf(row.get(lineColumnKey)).contains(canonicalId)) {
                return true;
            }
        }
        return false;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Upload from the <b>web fill page</b>: stores the file and makes the reading name it, in one
     * transaction.
     *
     * <h2>Why this is a separate entry point rather than a change to {@link #upload}</h2>
     *
     * <p>Reconciling inside the shared upload would apply it to the mobile API too, and there it
     * is actively wrong. {@link #enforceCount} reclaims rows that <em>nothing references</em> when
     * a field is at its ceiling — that is how a tablet whose reference has not been pushed yet can
     * still replace a capture. Referencing every upload the moment it lands removes every
     * candidate for reclamation, and the replacement is refused with a 409 instead. Three cases in
     * {@code AttachmentApiIntegrationTest} say so, and they were how this was caught.
     *
     * <p>The asymmetry is not an accident: <b>on the device the rows are the truth, on the server
     * they are only the part that has arrived.</b> A tablet maintains its own references and
     * submits them with the sheet, so the mobile path has nothing to repair. The web fill page is
     * the surface where a file and its reference were written at two different moments, and it is
     * the only one that needs this.
     */
    public Attachment uploadFromWebFill(String attachmentId,
                                        Long logSheetId,
                                        Long assetId,
                                        String fieldKey,
                                        InputStream content,
                                        Integer width,
                                        Integer height,
                                        Long durationMs) throws IOException {
        if (content == null) {
            throw new IllegalArgumentException("Attachment file is empty.");
        }
        // The reading names the file in the transaction that records it, or neither happens. Also runs
        // on the idempotent hit, which makes re-sending a file the natural way to repair a reference
        // that went missing before this existed.
        return upload(attachmentId, logSheetId, assetId, fieldKey,
                AttachmentStorageService.readAtMost(content, maxFileSizeBytes), width, height, durationMs,
                row -> adoptIntoFieldReference(
                        logSheetAccessService.requireWritableLogSheet(row.getLogSheetId()),
                        row.getAssetId(), row.getFieldKey(), null));
    }

    /**
     * Deletion from the web fill page: removes the file and stops the reading naming it, together.
     *
     * <p>Separate from {@link #delete} for the same reason as the upload above — the tablet's
     * delete queue drains against {@code delete} and the device owns its own references.
     */
    @Transactional
    public boolean deleteFromWebFill(String attachmentId) {
        Optional<Attachment> found = attachmentRepository.findById(attachmentId);
        if (found.isEmpty()) {
            return false;
        }
        // Read before the row goes: after the delete there is nothing left to ask.
        Attachment row = found.get();
        Long logSheetId = row.getLogSheetId();
        Long assetId = row.getAssetId();
        String fieldKey = row.getFieldKey();

        if (!delete(attachmentId)) {
            return false;
        }
        adoptIntoFieldReference(logSheetAccessService.requireWritableLogSheet(logSheetId),
                assetId, fieldKey, attachmentId);
        return true;
    }

    /**
     * Makes one entry's {@code form_data} agree with the attachments this sheet actually holds
     * for that field.
     *
     * <h2>The two failures this closes</h2>
     *
     * <p><b>Called only from the web fill page's endpoints</b> — see {@link #uploadFromWebFill}
     * for why applying it to the mobile API breaks {@code enforceCount}'s reclamation.
     *
     * <p>On that page files upload and delete immediately, against their own endpoints, while
     * {@code form_data} used to be rewritten only when the dialog's save button was pressed. So
     * the same screen could say two different things about one photograph:
     *
     * <ul>
     *   <li><b>Upload, then close the dialog.</b> The row and the file exist and nothing names
     *       them. The dialog shows the photograph (it lists the table), the card underneath says
     *       «ثبت نشده» (it reads {@code form_data}), and no sweep ever collects it —
     *       {@code AttachmentSweepService} deletes files with no row, and here the row is the
     *       thing nobody wants.</li>
     *   <li><b>Delete, then close the dialog.</b> The file is gone and {@code form_data} still
     *       names it, and «تأیید نهایی» would seal the sheet on that dead reference.</li>
     * </ul>
     *
     * <h2>It adopts; it never drops</h2>
     *
     * <p>The obvious implementation — rebuild the list from the rows, the way the PWA does on the
     * device — is <b>wrong on the server</b>, and the reason is the mobile push order. A tablet
     * submits the sheet <em>first</em> and uploads its attachments afterwards (the upload queue is
     * gated on the sheet having a server id), so between those two steps the server legitimately
     * holds a reading that names ids it has no rows for. Rebuilding from rows would delete exactly
     * those references, and the photographs would arrive with nothing pointing at them.
     *
     * <p>So an id is added when a row exists for it, and removed only when <em>this</em> call is
     * the deletion. Everything else is left alone.
     *
     * <p>The entry row is <b>locked</b> for the transaction first. Reading the rows back is what
     * lets this adopt a reference that went missing earlier, but on its own it does not survive
     * two overlapping uploads: under READ COMMITTED the second transaction cannot see the first's
     * uncommitted row, so it would rebuild the list without it and its write would drop the
     * other's reference. The lock serialises them, and the second then sees both.
     *
     * <h2>What it deliberately does not touch</h2>
     *
     * <ul>
     *   <li><b>No revision.</b> A revision means "this replaced a reading". Attaching a file is
     *       not that, and on deletion the file is already gone, so the row would point at
     *       nothing. Who uploaded what is on the attachment row's own {@code created_by_user_id}.</li>
     *   <li><b>No re-attribution.</b> {@code entry_source} and {@code filled_by_user_id} say who
     *       took the reading. Changing them because somebody attached a photograph is
     *       AGENTS.md gotcha #20 by another route.</li>
     *   <li><b>Nothing on an APPROVED sheet.</b> Uploads stay allowed there on purpose — a tablet
     *       that was offline at sign-off still holds real evidence — but writing into a
     *       signed-off record is a different act from storing the file, and it is not one an
     *       upload should perform silently. The row is kept, unreferenced, exactly as before.</li>
     *   <li><b>No severity recompute.</b> Attachment fields carry no thresholds, so
     *       {@code EntrySeverityEvaluator} has nothing to say about this change.</li>
     * </ul>
     *
     * <p>{@code updated_at} <em>is</em> stamped when something changes, and that is not
     * bookkeeping pedantry: leaving it would let a tablet holding the older base submit over the
     * new reference without {@code wouldBlankUnseenAnswer} ever seeing a conflict.
     *
     * @param removedId the id being deleted by this call, or {@code null} for an upload
     */
    private void adoptIntoFieldReference(LogSheet sheet, Long assetId, String fieldKey,
                                         String removedId) {
        if (sheet == null || fieldKey == null || fieldKey.isBlank()) {
            return;
        }
        // A signature is never ADOPTED: its value carries the signer and the hash of what it
        // covered, and only a save path can stamp those (SignatureValues). Writing a bare
        // reference here would be a drawing that vouches for nothing — and on the mobile path,
        // where the stamped value arrives before the bytes, it would overwrite the stamp. So an
        // upload leaves the field alone; a deletion of the drawing removes the signature whole.
        boolean signature = isSignatureFieldOf(sheet, assetId, fieldKey);
        if (signature && removedId == null) {
            return;
        }
        if (sheet.getStatus() == LogSheetStatus.APPROVED) {
            return;
        }
        // Locked, and only this one row: what follows is a read-modify-write of the map holding
        // the references, and two uploads to the same field would otherwise be free to overlap.
        // A null assetId locks the SHEET instead — same shape, same reason, the round's own form.
        LogSheetEntry entry = assetId == null ? null : logSheetEntryRepository
                .lockByLogSheetIdAndAssetId(sheet.getId(), assetId)
                .orElse(null);
        LogSheet lockedSheet = assetId == null
                ? logSheetRepository.lockById(sheet.getId()).orElse(null)
                : null;
        if (entry == null && lockedSheet == null) {
            return;
        }

        Map<String, Object> current = assetId == null
                ? lockedSheet.getSheetFormData()
                : entry.getFormData();
        Map<String, Object> formData = current == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(current);
        Object before = formData.get(fieldKey);

        if (signature) {
            if (!AttachmentReferences.idsOf(before).contains(removedId)) {
                return;
            }
            formData.remove(fieldKey);
            writeAdopted(sheet, assetId, entry, lockedSheet, formData);
            return;
        }

        List<String> ids = new ArrayList<>(AttachmentReferences.idsOf(before));
        if (removedId != null) {
            ids.remove(removedId);
        }
        // Read back rather than appending the one id, so a reference that went missing earlier is
        // adopted rather than merely not made worse. `removedId` is filtered here too, so the
        // result does not depend on whether the delete above has been flushed yet.
        //
        // This field's rows only — not every attachment on the sheet, which is what this used to
        // load on every upload and every deletion.
        // Live rows only: a void's evidence adopted here would write the departed operator's
        // photograph into the reading of the round's new owner.
        List<Attachment> forField = new ArrayList<>((assetId == null
                ? attachmentRepository.findByLogSheetIdAndFieldKeyAndAssetIdIsNull(sheet.getId(), fieldKey)
                : attachmentRepository.findByLogSheetIdAndAssetIdAndFieldKey(sheet.getId(), assetId, fieldKey))
                .stream().filter(Attachment::isLive).filter(a -> a.getReclaimedAt() == null).toList());
        // Oldest first, so the order the operator sees is the order they captured in — and the id
        // as a tie-break, because `uploaded_at` is a millisecond and two captures share one freely.
        // Without it the order of a tied pair would follow however the rows came back, the
        // comparison below would call that a change, and every upload would rewrite the reference
        // and re-stamp `updated_at` for nothing.
        forField.sort(Comparator
                .comparing(Attachment::getUploadedAt, Comparator.nullsFirst(Long::compareTo))
                .thenComparing(Attachment::getId));
        // Never a file only kept work names (see liveRoundFiles): adopting it would write a
        // refused reading's photo — after a handover, the departed operator's — into this one.
        Set<String> keptOnly = forField.isEmpty() ? Set.of() : keptWorkIds(sheet.getId());
        for (Attachment row : forField) {
            if (row.getId().equals(removedId) || ids.contains(row.getId())) {
                continue;
            }
            if (keptOnly.contains(storedId(row.getId()))) {
                continue;
            }
            ids.add(row.getId());
        }

        if (ids.isEmpty()) {
            // Removed, not written as an empty reference: `{type:'attachment', ids:[]}` is a key
            // that means "nothing attached", which reads as an answer to anything scanning
            // form_data. The PWA drops the key for the same reason.
            formData.remove(fieldKey);
        } else {
            formData.put(fieldKey, AttachmentReferences.toValue(ids));
        }
        if (Objects.equals(before, formData.get(fieldKey))) {
            return;
        }
        // Opened on the page by an answer that is not saved yet (roadmap §84). The dialog posts the file
        // with that answer; adopted now, a dialog closed without saving would leave a photograph on a
        // question nobody was asked.
        if (removedId == null && !isAskedNow(sheet, assetId, fieldKey, formData)) {
            return;
        }
        writeAdopted(sheet, assetId, entry, lockedSheet, formData);
    }

    /** The write half of {@link #adoptIntoFieldReference}, shared with its signature branch. */
    private void writeAdopted(LogSheet sheet, Long assetId, LogSheetEntry entry, LogSheet lockedSheet,
                              Map<String, Object> formData) {
        long now = System.currentTimeMillis();
        if (assetId == null) {
            // The round's own form. `sheet_form_updated_at` moves because the answer did — a
            // reference is an answer — but authorship is NOT re-stamped here: whoever uploaded
            // the file is already recorded on the attachment row, and claiming they answered
            // the question would overwrite the person who actually did.
            lockedSheet.setSheetFormData(formData.isEmpty() ? null : formData);
            lockedSheet.setSheetFormUpdatedAt(now);
            logSheetRepository.save(lockedSheet);
            return;
        }
        entry.setFormData(formData);
        if (entry.getCreatedAt() == null) {
            entry.setCreatedAt(now);
        }
        entry.setUpdatedAt(now);
        logSheetEntryRepository.save(entry);
    }

    @Transactional(readOnly = true)
    public List<Attachment> findForEntry(Long logSheetId, Long assetId) {
        return attachmentRepository.findByLogSheetIdAndAssetIdOrderByUploadedAtAsc(logSheetId, assetId);
    }

    @Transactional(readOnly = true)
    public List<Attachment> findForLogSheet(Long logSheetId) {
        return attachmentRepository.findByLogSheetIdOrderByUploadedAtAsc(logSheetId);
    }

    @Transactional(readOnly = true)
    public List<Attachment> findForFormSubmission(Long submissionId) {
        return attachmentRepository.findByFormSubmissionIdOrderByUploadedAtAsc(submissionId);
    }


    /**
     * The kind this field accepts, verified against the sheet's own frozen definitions.
     *
     * <p>Reading the kind from the sheet's snapshot rather than from the request is what stops
     * a client attaching a photo to a numeric field, or claiming a field is an image field
     * when it is not. It also means the answer matches the form the operator actually saw.
     */
    /**
     * What a piece of media hangs off: one asset on the round, or the round's own form.
     *
     * <p>Those are the only two, and the difference between them is a null {@code assetId} —
     * which is exactly what the column now stores. Carrying them as one value keeps the five
     * helpers below on one code path instead of growing a parallel set that would drift the
     * first time either was fixed.
     *
     * @param entry   the entry, or null for the round-level form
     * @param formData the map this owner's references live in — {@code log_sheet_entries.form_data}
     *                 or {@code log_sheets.sheet_form_data}
     * @param questions the definitions this owner's fields resolve from
     */
    private record MediaOwner(Long logSheetId,
                              Long assetId,
                              LogSheetEntry entry,
                              Map<String, Object> formData,
                              List<FieldDefinition> questions) {

        boolean isSheetLevel() {
            return assetId == null;
        }
    }

    /**
     * Resolves the owner, and refuses an upload that names neither.
     *
     * <p>A null {@code assetId} is only accepted when the round actually asks questions of its
     * own; otherwise it is a request inventing an owner, and the field lookup below would fail
     * with a less useful message.
     */
    private MediaOwner requireOwner(LogSheet sheet, Long assetId) {
        if (assetId == null) {
            List<FieldDefinition> questions = sheetFieldService.resolveForSheet(sheet);
            if (questions.isEmpty()) {
                throw new IllegalArgumentException(
                        "This log sheet has no round-level questions to attach to.");
            }
            return new MediaOwner(sheet.getId(), null, null, sheet.getSheetFormData(), questions);
        }
        LogSheetEntry entry = requireEntry(sheet, assetId);
        return new MediaOwner(sheet.getId(), assetId, entry, entry.getFormData(),
                fieldDefinitionsService.resolveForEntry(sheet, entry));
    }

    private LogSheetEntry requireEntry(LogSheet sheet, Long assetId) {
        if (assetId == null) {
            throw new IllegalArgumentException("Attachment asset and field are required.");
        }
        return logSheetEntryRepository.findByLogSheetId(sheet.getId()).stream()
                .filter(e -> assetId.equals(e.getAssetId()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Asset is not part of this log sheet."));
    }

    /**
     * The kind of media a field accepts, from <b>that owner's</b> definitions.
     *
     * <p>Per asset, not per class, for an entry: a {@code FULL} asset may carry a photo or voice
     * field its class does not have, and resolving by class alone would refuse an upload for a
     * control the fill form has already offered the operator. For the round's own form there is
     * no class in the first place — the questions are the definitions.
     */
    /** Whether this owner's field is a {@code signature} (roadmap §32). */
    private static boolean isSignatureField(MediaOwner owner, String fieldKey) {
        return owner.questions().stream()
                .anyMatch(fd -> fieldKey.equals(fd.getKey()) && SignatureValues.isSignatureField(fd.getDataType()));
    }

    /**
     * The same, from a sheet and an asset id. False when the owner cannot be resolved: the
     * callers have already resolved it once, so this only guards a race with a deletion, where
     * the ordinary reconciliation is the conservative answer.
     */
    private boolean isSignatureFieldOf(LogSheet sheet, Long assetId, String fieldKey) {
        try {
            return isSignatureField(requireOwner(sheet, assetId), fieldKey);
        } catch (IllegalArgumentException unresolvable) {
            return false;
        }
    }

    private boolean isAskedNow(LogSheet sheet, Long assetId, String fieldKey, Map<String, Object> answers) {
        List<FieldDefinition> fields = requireOwner(sheet, assetId).questions();
        return fields.stream().filter(f -> fieldKey.equals(f.getKey())).findFirst()
                .map(FieldDependencies.evaluate(fields, answers)::isAsked).orElse(true);
    }

    private AttachmentKind resolveKindForField(MediaOwner owner, String fieldKey) {
        if (fieldKey == null || fieldKey.isBlank()) {
            throw new IllegalArgumentException("Attachment asset and field are required.");
        }
        FieldDefinition field = owner.questions().stream()
                .filter(fd -> fieldKey.equals(fd.getKey()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(owner.isSheetLevel()
                        ? "Field '" + fieldKey + "' is not a question on this log sheet."
                        : "Field '" + fieldKey + "' is not part of this asset's class."));

        AttachmentKind kind = AttachmentKind.forFieldDataType(field.getDataType());
        if (kind == null) {
            throw new IllegalArgumentException(
                    "Field '" + fieldKey + "' does not accept attachments.");
        }
        return kind;
    }


    public record DownloadedAttachment(Attachment attachment, org.springframework.core.io.Resource content) {}
}
