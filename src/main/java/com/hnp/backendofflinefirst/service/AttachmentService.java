package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AttachmentIds;
import com.hnp.backendofflinefirst.domain.AttachmentKind;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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

    private final AppSettingsService appSettingsService;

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
    @Transactional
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

        // Looked up as sent first: a row written before ids were canonicalised may be in upper
        // case, and it must still resolve to an idempotent hit rather than a second insert that
        // would collide on the storage key.
        Optional<Attachment> existing = attachmentRepository.findById(attachmentId);
        if (existing.isEmpty() && !canonicalId.equals(attachmentId)) {
            existing = attachmentRepository.findById(canonicalId);
        }
        if (existing.isPresent()) {
            return answerRetry(existing.get(), logSheetId, assetId, fieldKey, canonicalId);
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
            enforceCount(owner, fieldKey, kind, maxForField);
        } else {
            enforceEvidenceCount(owner, fieldKey, kind, evidenceFor, maxForField);
        }

        String storageKey = storageService.store(canonicalId, content, detected);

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
        attachment.setStorageKey(storageKey);
        attachment.setUploadedAt(System.currentTimeMillis());
        attachment.setCreatedByUserId(SecurityUtils.currentUserId());
        attachment.setVoidSubmissionId(evidenceFor != null ? evidenceFor.getId() : null);
        return attachmentRepository.save(attachment);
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
            return new Destination(sheet, evidenceFor);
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
     * <h2>The dead end this exists to end</h2>
     *
     * <p>The ceiling used to count every row for the triple, whatever it was for. An operator on
     * a one-video field recorded a clip, it uploaded, they re-recorded — and the device's
     * server-side delete of the first one never landed (see the PWA's {@code removeAttachment}).
     * The server then held one video that <b>nothing referenced</b>, the field was full forever,
     * and the replacement was refused on every sync pass for the rest of the round: {@code 409},
     * retryable by design, retried eleven times in the log and unable to ever succeed. There was
     * no way out from the tablet, because the operator cannot delete a file the device has
     * forgotten.
     *
     * <p>So a row this entry's {@code form_data} does not point at is not evidence — it is a
     * leftover from a capture that was replaced — and when the ceiling is otherwise reached the
     * <b>oldest such leftover is deleted to make room</b>. The total for a field never exceeds
     * the configured maximum, so a hand-rolled client gains nothing: it can replace, not
     * accumulate.
     *
     * <h2>What is never reclaimed</h2>
     *
     * <p>Anything some reading points at: this entry's current {@code form_data}, any of its
     * <b>revisions</b> (a superseded photo is what «مقادیر پیشین» shows a reviewer), and any
     * <b>void submission</b> on the sheet (a refused payload is kept precisely so a supervisor
     * can look at what arrived). If every row for the field is spoken for, the upload is refused
     * exactly as before — the field really is full.
     *
     * <p>What is bounded is <b>rows</b>, not ids the reading mentions. A reference with no row
     * is ambiguous — a capture still queued on a device, or a pointer left behind by a delete —
     * and counting it would turn the second case into a fresh dead end. The total stays bounded
     * anyway, because a queued capture is judged by this same rule the moment its bytes land.
     *
     * <p>The reference normally arrives <em>before</em> the bytes: the id is minted on the device
     * at capture time and written into {@code form_data} immediately, while the progress push
     * runs earlier in the sync pass than the attachment queue. So on the shipping client an
     * upload's own reference is already here when it lands, and an unreferenced row really is a
     * leftover rather than a sibling still on its way.
     */
    private void enforceCount(MediaOwner owner, String fieldKey, AttachmentKind kind, int max) {
        List<Attachment> forField = attachmentsFor(owner, fieldKey).stream()
                .filter(a -> a.getKind() == kind)
                .toList();

        Set<String> referenced = referencedIds(owner, fieldKey);

        // Rows are what is bounded — not ids the reading mentions.
        //
        // A reference with no row is ambiguous: it is either a capture still queued on a device
        // or a leftover pointer to something already deleted, and nothing here can tell those
        // apart. Counting it would make the second case a fresh dead end — a supervisor deleting
        // a photo in the panel would wedge the field until somebody rewrote `form_data`. Not
        // counting it costs nothing, because the total is still bounded: the moment that queued
        // capture's bytes arrive it becomes a row and is judged by exactly this rule. That path
        // is self-healing, too — an unreferenced row admitted while a referenced one was in
        // flight is a leftover by the time the referenced one lands, so it is the row reclaimed.
        //
        // `+ 1` is this upload: reaching here means its id has no row, because an id that does
        // returned on the idempotent path far above.
        long eventual = forField.size() + 1;
        if (eventual <= max) {
            return;
        }

        Set<String> protectedIds = protectedAttachmentIds(owner, referenced);
        List<Attachment> leftovers = forField.stream()
                .filter(a -> !protectedIds.contains(a.getId()))
                .sorted(Comparator.comparing(
                        Attachment::getUploadedAt, Comparator.nullsFirst(Long::compareTo)))
                .toList();

        // Only as many as the ceiling actually requires, oldest first. Reclaiming every leftover
        // whenever one exists would be tidier and wrong: on a three-photo field a sibling whose
        // reference has not been pushed yet looks exactly like a leftover, and there is no
        // reason to touch it while there is room for both.
        long needed = eventual - max;
        if (leftovers.size() < needed) {
            // IllegalStateException → 409, not IllegalArgumentException → 400, and the
            // difference is load-bearing for the mobile client. Every other refusal in this
            // method is about the payload: the same bytes will be refused forever, so the
            // upload queue parks the file and stops retrying. This one is about *state* — the
            // field is full right now — and it stops being true the moment a slot frees. A
            // client that cannot tell them apart either retries a doomed file forever or
            // permanently buries one that would succeed on the next pass.
            throw new IllegalStateException(
                    "تعداد پیوست این فیلد به حد مجاز رسیده است (حداکثر " + max + ").");
        }

        for (int i = 0; i < needed; i++) {
            Attachment leftover = leftovers.get(i);
            log.info("[ATTACHMENT] reclaiming unreferenced {} on sheet={} asset={} field={} id={}",
                    kind, owner.logSheetId(),
                    owner.isSheetLevel() ? "(sheet form)" : owner.assetId(),
                    fieldKey, leftover.getId());
            attachmentRepository.delete(leftover);
            deleteFileAfterCommit(leftover.getStorageKey());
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
    private Set<String> protectedAttachmentIds(MediaOwner owner, Set<String> referenced) {
        Set<String> out = new LinkedHashSet<>(referenced);
        if (owner.isSheetLevel()) {
            // The round-level history, which is this owner's own: a correction's superseded
            // answers may still name a photo, and reclaiming it would leave the history
            // pointing at a file that no longer exists.
            sheetRevisionRepository.findByLogSheetIdOrderByIdAsc(owner.logSheetId())
                    .forEach(rev -> collectIds(rev.getFormData(), out));
        } else {
            revisionRepository.findByLogSheetEntryIdOrderByIdAsc(owner.entry().getId())
                    .forEach(rev -> collectIds(rev.getFormData(), out));
        }
        // Void submissions are per sheet either way: a refused payload is kept so a supervisor
        // can see what arrived, and it may name media of either owner — the per-asset readings in
        // `payload`, and the round's own answers in `sheet_form_data` (V14). Reading only the
        // first left a photo the departed operator attached to a round question unprotected,
        // reclaimable as a leftover the moment that field was full.
        voidSubmissionRepository.findByLogSheetId(owner.logSheetId())
                .forEach(sub -> {
                    if (sub.getPayload() != null) {
                        sub.getPayload().forEach(row -> collectIds(row, out));
                    }
                    collectIds(sub.getSheetFormData(), out);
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

    /** Every attachment id anywhere in one form-data-shaped map, canonicalised. */
    private static void collectIds(Map<String, Object> data, Set<String> into) {
        if (data == null) return;
        AttachmentReferences.extract(data).values()
                .forEach(ids -> ids.forEach(id -> {
                    if (id != null && !id.isBlank()) into.add(AttachmentIds.canonicalise(id));
                }));
        // A void submission payload is one whole entry, so its readings sit under `formData`.
        Object nested = data.get("formData");
        if (nested instanceof Map<?, ?> map) {
            Map<String, Object> typed = new LinkedHashMap<>();
            map.forEach((k, v) -> typed.put(String.valueOf(k), v));
            collectIds(typed, into);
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
                out.add(AttachmentIds.canonicalise(id));
            }
        }
        return out;
    }

    /**
     * Metadata plus the file to stream, refused unless the caller may see the owning sheet.
     * The bytes are not read here (issue B-15): a 20 MB video used to be held whole in heap per
     * viewer, and a {@code byte[]} body cannot answer a {@code Range} request.
     */
    @Transactional(readOnly = true)
    public DownloadedAttachment download(String attachmentId) throws IOException {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new IllegalArgumentException("Attachment not found."));
        requireAttachmentReadable(attachment);

        if (!storageService.exists(attachment.getStorageKey())) {
            // Row without bytes: recoverable only by re-upload, so say so rather than 500.
            throw new IllegalStateException("Attachment file is missing from storage.");
        }
        return new DownloadedAttachment(attachment, storageService.resource(attachment.getStorageKey()));
    }

    private void requireAttachmentReadable(Attachment attachment) {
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
        if (attachment.getFormSubmissionId() != null) {
            return deleteFormAttachment(attachment);
        }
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
    @Transactional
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

    @Transactional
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

    @Transactional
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

    @Transactional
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
        FormSubmission submission = formAccessService.requireVisibleForUpdate(userId, formSubmissionId);
        Optional<Attachment> existing = attachmentRepository.findById(attachmentId);
        if (existing.isEmpty() && !canonicalId.equals(attachmentId)) {
            existing = attachmentRepository.findById(canonicalId);
        }
        if (existing.isPresent()) {
            Attachment row = existing.get();
            if (Objects.equals(row.getFormSubmissionId(), formSubmissionId)
                    && Objects.equals(row.getFieldKey(), fieldKey)) {
                return row;
            }
            throw new AttachmentIdTakenException();
        }

        String rowId = blankToNull(lineRowId);
        String columnKey = blankToNull(lineColumnKey);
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

        String storageKey = storageService.store(canonicalId, content, detected);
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
        attachment.setStorageKey(storageKey);
        attachment.setUploadedAt(System.currentTimeMillis());
        attachment.setCreatedByUserId(userId);
        return attachmentRepository.save(attachment);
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
    @Transactional
    public Attachment uploadFromWebFill(String attachmentId,
                                        Long logSheetId,
                                        Long assetId,
                                        String fieldKey,
                                        InputStream content,
                                        Integer width,
                                        Integer height,
                                        Long durationMs) throws IOException {
        Attachment saved = upload(attachmentId, logSheetId, assetId, fieldKey, content,
                width, height, durationMs);
        // Also runs on the idempotent hit, which makes re-sending a file the natural way to repair
        // a reference that went missing before this existed.
        adoptIntoFieldReference(
                logSheetAccessService.requireWritableLogSheet(saved.getLogSheetId()),
                saved.getAssetId(), saved.getFieldKey(), null);
        return saved;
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
                .stream().filter(Attachment::isLive).toList());
        // Oldest first, so the order the operator sees is the order they captured in — and the id
        // as a tie-break, because `uploaded_at` is a millisecond and two captures share one freely.
        // Without it the order of a tied pair would follow however the rows came back, the
        // comparison below would call that a change, and every upload would rewrite the reference
        // and re-stamp `updated_at` for nothing.
        forField.sort(Comparator
                .comparing(Attachment::getUploadedAt, Comparator.nullsFirst(Long::compareTo))
                .thenComparing(Attachment::getId));
        for (Attachment row : forField) {
            if (row.getId().equals(removedId) || ids.contains(row.getId())) {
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
