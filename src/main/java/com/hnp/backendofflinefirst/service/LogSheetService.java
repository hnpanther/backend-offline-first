package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.EntrySeverityEvaluator;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LocationValues;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.dto.LogSheetProgressItem;
import com.hnp.backendofflinefirst.dto.LogSheetProgressResult;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport.ValidationIssue;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.logging.BusinessEventLogger;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Completion of server-generated log sheets, from either the offline mobile app
 * (batch sync) or the server web UI. Core rules:
 * <ul>
 *   <li>only the current assignee may complete a sheet;</li>
 *   <li>the deadline is judged against the device completion time ({@code completedAt}),
 *       never the sync time — so work finished within the window offline is always
 *       accepted even if synced much later;</li>
 *   <li>a submission from anyone who is no longer the assignee (e.g. after a
 *       supervisor takeover) is stored but flagged {@code SUPERSEDED} and does not
 *       overwrite the authoritative sheet;</li>
 *   <li>replayed offline submits are idempotent via {@code clientActionId};</li>
 *   <li>completion and expiry race via atomic conditional updates so SUBMITTED cannot be
 *       overwritten by EXPIRED, and on-time offline completion can still win after EXPIRED;</li>
 *   <li>mobile submits may only update entries for assets already on the sheet;
 *       foreign asset ids are rejected and omitted assets are never deleted.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LogSheetService {

    /** Statuses from which a sheet may still become SUBMITTED (including scheduler EXPIRED). */
    static final List<LogSheetStatus> COMPLETABLE_STATUSES = List.of(
            LogSheetStatus.PENDING,
            LogSheetStatus.ASSIGNED,
            LogSheetStatus.IN_PROGRESS,
            LogSheetStatus.EXPIRED);

    /** Statuses the expiry scheduler may still mark EXPIRED. */
    static final List<LogSheetStatus> OPEN_FOR_EXPIRY_STATUSES = List.of(
            LogSheetStatus.PENDING,
            LogSheetStatus.ASSIGNED,
            LogSheetStatus.IN_PROGRESS);

    private final LogSheetRepository logSheetRepository;
    private final LookupAnswerService lookupAnswerService;
    private final AssetAnswerService assetAnswerService;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final LogSheetVoidSubmissionRepository voidSubmissionRepository;
    private final LogSheetActionLogger actionLogger;
    private final AssetStatusRequestService assetStatusRequestService;
    /**
     * A completion writes one row here and nothing else about alarms: the evaluation runs after
     * the commit, so an operator's delivered round can never fail because of an alarm (V17).
     */
    private final com.hnp.backendofflinefirst.service.alarm.AlarmQueue alarmQueue;
    private final RateOfChangeApplier rateOfChangeApplier;
    private final OperationalUnitScopeService scopeService;
    private final BusinessEventLogger businessEventLogger;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final LogSheetEntryRevisionService revisionService;
    private final LogSheetFieldService sheetFieldService;
    /** Null in a unit test that builds this service without the instruction store. */
    private final InstructionBlockService instructionBlocks;
    private final LogSheetRevisionService sheetRevisionService;
    private final PlatformTransactionManager transactionManager;
    private final SignatureVerificationService signatureVerificationService;
    private final LogSheetAccessService logSheetAccessService;

    /**
     * One transaction per batch item — see {@link #submitBatch}. Built lazily rather than injected
     * because Boot auto-configures a transaction manager and not a template, and a plain unit test
     * builds this service with {@code new}.
     */
    private volatile TransactionTemplate perItemTransaction;

    /**
     * Caps items per sync batch — the whole batch runs in one DB transaction (see below),
     * so an unbounded array could tie up a connection/thread for an unreasonable time.
     * Field-level default (not {@code final}) lets plain unit tests that build this service
     * without Spring keep a sane value; the real app overrides it via {@code @Value}.
     */
    @Value("${app.sync.batch-max-items}")
    private int batchMaxItems = 500;

    /**
     * How far into the server's own future a tablet's completion time may lie before it is
     * refused as a clock fault (issue B-17, V28). Inside this window it is kept as reported —
     * clocks drift, and a minute's disagreement is noise, not a claim. Beyond it, the server's
     * receipt time is stored instead and the claim is kept in {@code completed_at_reported}.
     * A field default for the same reason as {@link #batchMaxItems}.
     */
    @Value("${app.sync.device-clock-future-tolerance-ms:300000}")
    private long deviceClockFutureToleranceMs = 300_000L;

    // ---------------------------------------------------------------- mobile sync

    /**
     * Delivers a tablet's queue, <b>one item at a time, each in its own transaction</b>.
     *
     * <p><b>Finding 18e.</b> This used to be one {@code @Transactional} method looping over up to
     * 500 items while collecting a per-item result — and the two halves of that sentence
     * contradict each other. Every refusal this code <em>decides</em> is a return value, so the
     * ordinary paths were fine; but anything that <em>threw</em> rolled the whole transaction back,
     * discarding the completions already accepted, the void-submission rows written for superseded
     * ones, and the per-item results that would have told the device which was which. No work was
     * lost — {@code clientActionId} makes the retry free and nothing had been committed — but an
     * item that throws deterministically takes the other 499 with it on every pass, and the
     * operator watches a queue that never drains with nothing on the server naming the poison.
     *
     * <p>A batch is a transport optimisation, not a unit of work: each sheet is one operator's
     * finished round and means nothing to the next one. So the transaction boundary belongs around
     * the item. What is kept inside that boundary is what has to be atomic — the compare-and-set
     * that claims {@code SUBMITTED}, the entries merged under it, and the asset status requests it
     * raises. What is given up is cross-item atomicity, which never had a meaning.
     *
     * <p><b>The propagation is {@code REQUIRED}, and that is deliberate.</b> Nothing wraps this
     * call in a transaction — the controller is the only caller and is not transactional — so each
     * item begins and commits one of its own, which is the isolation this method exists for.
     * {@code REQUIRES_NEW} would buy nothing in production and would break the test suite in a way
     * worth understanding: a class-level {@code @Transactional} integration test seeds its rows
     * inside a transaction that is never committed, and a suspended-and-new transaction reads at
     * READ COMMITTED, so the sheet the test just created does not exist as far as the item is
     * concerned. See AGENTS.md #138. <b>If a caller is ever added that is itself transactional,
     * this isolation silently disappears</b> — the item would join that transaction and one
     * failure would again take the batch with it.
     */
    public List<LogSheetSubmitResult> submitBatch(List<LogSheetDto> dtos) {
        List<LogSheetSubmitResult> results = new ArrayList<>();
        if (dtos == null) return results;
        if (dtos.size() > batchMaxItems) {
            throw new IllegalArgumentException(
                    "Batch has " + dtos.size() + " items; maximum allowed is " + batchMaxItems + ".");
        }
        for (LogSheetDto dto : dtos) {
            results.add(submitOneIsolated(dto));
        }
        return results;
    }

    /** One item, committed or rolled back on its own, and never able to fail the batch. */
    private LogSheetSubmitResult submitOneIsolated(LogSheetDto dto) {
        try {
            return perItemTransaction().execute(status -> submitOne(dto));
        } catch (RuntimeException e) {
            // ERROR is already in the vocabulary this endpoint returns and the PWA already parks
            // it with its message, so a poisoned item becomes one failed row the operator can be
            // told about instead of a batch that cannot be delivered.
            log.error("Submit failed for log sheet {} (localId {}); the rest of the batch is "
                    + "unaffected: {}", dto.getServerId(), dto.getLocalId(), e.getMessage(), e);
            businessEventLogger.error("SYNC_SUBMIT_ITEM", "localId=" + dto.getLocalId(), e);
            return new LogSheetSubmitResult(dto.getLocalId(),
                    dto.getServerId() != null ? dto.getServerId() : dto.getId(),
                    "This log sheet could not be processed.", isRetryableStorageFailure(e) ? "RETRY_LATER" : "ERROR");
        }
    }

    static boolean isRetryableStorageFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.springframework.dao.TransientDataAccessException
                    || cause instanceof org.springframework.jdbc.CannotGetJdbcConnectionException
                    || cause instanceof java.sql.SQLTransientException) return true;
            if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (state.startsWith("08") || state.startsWith("40") || state.equals("55P03")
                        || state.equals("57P01") || state.equals("57P02") || state.equals("57P03")) return true;
            }
        }
        return false;
    }

    /** One item, committed or rolled back on its own, for the progress queue. */
    private LogSheetProgressResult saveProgressOneIsolated(LogSheetProgressItem item) {
        try {
            return perItemTransaction().execute(status -> saveProgressOne(item));
        } catch (RuntimeException e) {
            log.error("Progress report failed for log sheet {} (localId {}); the rest of the batch "
                    + "is unaffected: {}", item.getServerId(), item.getLocalId(), e.getMessage(), e);
            return progressResult(item, item.getServerId() != null ? item.getServerId() : item.getId(),
                    "This progress report could not be processed.", "ERROR", null);
        }
    }

    private TransactionTemplate perItemTransaction() {
        TransactionTemplate existing = perItemTransaction;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (perItemTransaction == null) {
                TransactionTemplate template = new TransactionTemplate(transactionManager);
                template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
                perItemTransaction = template;
            }
            return perItemTransaction;
        }
    }

    private LogSheetSubmitResult submitOne(LogSheetDto dto) {
        Long serverId = dto.getServerId() != null ? dto.getServerId() : dto.getId();
        if (serverId == null) {
            return new LogSheetSubmitResult(dto.getLocalId(), null,
                    "Log sheet server id was not provided.", "ERROR");
        }
        LogSheet sheet = logSheetRepository.findById(serverId).orElse(null);
        if (sheet == null) {
            return new LogSheetSubmitResult(dto.getLocalId(), serverId, SHEET_NOT_FOUND, "ERROR");
        }

        Long currentUserId = SecurityUtils.currentUserId();
        String fingerprint = VoidPayloadFingerprint.of(entriesToPayload(dto.getEntries()), dto.getSheetFormData());
        var receipt = actionLogger.receipt(dto.getClientActionId()).orElse(null);
        if (receipt != null && (!Objects.equals(receipt.getActorUserId(), currentUserId)
                || !Objects.equals(receipt.getLogSheetId(), serverId))) {
            return new LogSheetSubmitResult(dto.getLocalId(), serverId, "Delivery key already used.", "ERROR");
        }
        boolean samePayload = receipt != null && fingerprint != null && fingerprint.equals(receipt.getPayloadHash());
        if (samePayload && receipt.getAction() == LogSheetActionType.COMPLETE && !dto.isEvidenceOnly()) {
            return new LogSheetSubmitResult(dto.getLocalId(), serverId, null, "DUPLICATE");
        }
        boolean replayOfKeptVoid = receipt != null;
        long now = System.currentTimeMillis();
        // Issue B-17: the deadline is judged on the tablet's clock, so a clock running fast could
        // make on-time work late and a stored completion time lie in the future. A time beyond the
        // tolerance is replaced by the receipt time — the latest moment the work can truly have
        // been finished — and the claim itself is kept beside it (completed_at_reported).
        long reportedCompletedAt = firstNonNull(dto.getCompletedAt(), dto.getSubmittedAt(), now);
        long completedAt = notInTheFuture(reportedCompletedAt, now);
        if (completedAt != reportedCompletedAt) {
            log.warn("Log sheet {}: the device reported completion at {}, {} ms in the server's future; "
                            + "stored as the receipt time {} (user {}, clock offset the app applied: {})",
                    serverId, reportedCompletedAt, reportedCompletedAt - now, now, currentUserId,
                    dto.getClientClockOffsetMs());
        }

        if (dto.isEvidenceOnly() || (receipt != null && (!samePayload || receipt.getAction() != LogSheetActionType.SUPERSEDE))) {
            return voidSubmission(sheet, dto, currentUserId, completedAt, now, "Conflicting offline evidence.");
        }
        String unknownKey = sheet.getEntrySchema() != null && hasClaimOn(sheet, currentUserId)
                ? unknownIssuedKey(sheet, dto.getEntries()) : null;
        if (unknownKey != null) return new LogSheetSubmitResult(dto.getLocalId(), serverId, unknownKey, "VALIDATION_ERROR");

        // Already completed: idempotent for the completer, otherwise a superseded late sync.
        // `isCompleted()`, not SUBMITTED: an approved round is finished too, and a tablet coming
        // back from a week offline must be told "somebody already completed this" rather than
        // falling through to the deadline branch and being told its clock was wrong.
        if (sheet.getStatus() != null && sheet.getStatus().isCompleted()) {
            return voidSubmission(sheet, dto, currentUserId, completedAt, now,
                    Objects.equals(currentUserId, sheet.getCompletedByUserId()) ? "This log sheet is already completed."
                            : "This log sheet was already completed by someone else.");
        }

        // A submission from someone who is not the current assignee is voided
        // (covers supervisor takeover while the operator was offline).
        if (SecurityUtils.isUnitScopedOnly() && !currentUserId.equals(sheet.getAssigneeUserId())) {
            return voidSubmission(sheet, dto, currentUserId, completedAt, now,
                    "This log sheet is no longer assigned to you.");
        }

        // Issue B-01: a round finished after its deadline is refused AND KEPT. Before V25 both
        // branches below built the EXPIRED answer by hand and stored nothing, although §6 of
        // log-sheets.md promised a void submission — and the device, believing the server certain
        // to refuse, did not even send it. Now the payload lands in log_sheet_void_submissions
        // like every other refusal, the answer says `kept`, and `extend` is how a supervisor
        // makes it stand: an extended deadline re-queues the completion on the tablet.
        if (sheet.getStatus() == LogSheetStatus.EXPIRED) {
            if (sheet.getDueAt() == null || completedAt > sheet.getDueAt()) {
                return voidSubmission(sheet, dto, currentUserId, completedAt, now,
                        DEADLINE_PASSED, "EXPIRED");
            }
            // Scheduler marked EXPIRED while device was offline; accept if completed before dueAt.
        }
        // Deadline judged on device completion time, not the (possibly late) sync time.
        if (sheet.getDueAt() != null && completedAt > sheet.getDueAt()) {
            int expired = logSheetRepository.expireIfStillOpenAndOverdue(
                    serverId, now, LogSheetStatus.EXPIRED, OPEN_FOR_EXPIRY_STATUSES);
            if (expired == 1) {
                actionLogger.record(serverId, LogSheetActionType.EXPIRE, ActionSource.MOBILE,
                        currentUserId, sheet.getAssigneeUserId(), null, completedAt, null);
            }
            return voidSubmission(sheet, dto, currentUserId, completedAt, now,
                    DEADLINE_PASSED, "EXPIRED");
        }

        LogSheetSubmitResult entryValidation = validateSubmittedEntries(dto, serverId);
        if (entryValidation != null) {
            return entryValidation;
        }

        LogSheetSubmitResult formValidation = validateSubmittedFormData(sheet, dto);
        if (formValidation != null) {
            return formValidation;
        }

        LogSheetSubmitResult sheetFormValidation = validateSubmittedSheetForm(sheet, dto);
        if (sheetFormValidation != null) {
            return sheetFormValidation;
        }

        // Claim SUBMITTED first so a losing concurrent submit cannot flush entry formData.
        // Assignee is re-checked atomically so takeover/reassign/release cannot race past the
        // earlier ownership guard above.
        if (!tryApplyCompletion(sheet, currentUserId, completedAt,
                notInTheFuture(firstNonNull(dto.getSubmittedAt(), completedAt), now),
                now, dto.getOperatorName(), dto.getSyncStatus(), ActionSource.MOBILE,
                dto.getClientActionId(), fingerprint, replayOfKeptVoid,
                SecurityUtils.isUnitScopedOnly())) {
            return resolveFailedCompletion(sheet, dto, currentUserId, completedAt, now);
        }
        // Written on every completion, nulls included: a round a supervisor reopened and this
        // tablet completed again must not keep the clock note of its previous completion.
        logSheetRepository.recordCompletionClock(
                serverId, reportedIfReplaced(dto, completedAt), dto.getClientClockOffsetMs());
        mergeMobileEntryUpdates(sheet, dto.getEntries(), currentUserId);
        // The round's own answers, on a FRESH read. `tryApplyCompletion` moved the row through a
        // bulk update with clearAutomatically, so the instance above is detached and still says
        // what the status was before — and that status is stamped onto any revision row this
        // writes. Reading again costs one query on a path that already does several, and it is
        // the difference between a history row that says IN_PROGRESS and one that says SUBMITTED.
        if (dto.getSheetFormData() != null) {
            LogSheet freshForSheetForm = require(serverId);
            if (applyMobileSheetFormValues(
                    freshForSheetForm, dto.getSheetFormData(), currentUserId, now)) {
                logSheetRepository.save(freshForSheetForm);
            }
        }
        // After the entries are persisted, never before: the reading to act on is the one that
        // was actually stored, not the one in the request that validation might still have
        // altered. This raises requests for a supervisor to decide — completing a round proposes
        // an asset's new state, it does not declare it.
        assetStatusRequestService.raiseFromCompletedSheet(sheet, currentUserId);
        alarmQueue.request(serverId, "COMPLETED");
        return new LogSheetSubmitResult(dto.getLocalId(), serverId, null, "SUBMITTED");
    }

    /**
     * Rejects assets that are not already on the server-generated log sheet.
     * The mobile client may only update entries for assets assigned at sheet creation.
     */
    private LogSheetSubmitResult validateSubmittedEntries(LogSheetDto dto, Long serverId) {
        String message = foreignAssetMessage(dto.getEntries(), serverId);
        return message == null
                ? null
                : new LogSheetSubmitResult(dto.getLocalId(), serverId, message, "ERROR");
    }

    /**
     * "None of these assets is a stranger to this sheet", as a message or {@code null}.
     *
     * <p>Shared by the submit and progress paths because it is the same rule and the same
     * failure: a client may update the assets the server put on the round and no others. Adding
     * one would forge a reading for equipment nobody was asked to inspect, and would do it
     * against a sheet whose frozen asset list is the whole basis for trusting the round.
     */
    private String foreignAssetMessage(List<LogSheetEntryDto> submitted, Long serverId) {
        if (submitted == null || submitted.isEmpty()) {
            return null;
        }

        Set<Long> allowedAssetIds = logSheetEntryRepository.findByLogSheetId(serverId).stream()
                .map(LogSheetEntry::getAssetId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        List<Long> foreign = new ArrayList<>();
        for (LogSheetEntryDto entry : submitted) {
            Long assetId = entry.getAssetId();
            if (assetId == null) {
                continue;
            }
            if (!allowedAssetIds.contains(assetId)) {
                foreign.add(assetId);
            }
        }
        if (foreign.isEmpty()) {
            return null;
        }
        String ids = foreign.stream().distinct().map(String::valueOf).collect(Collectors.joining(", "));
        return "Asset(s) not part of this log sheet (ids: " + ids + ").";
    }

    /**
     * Validates all sheet entries against the frozen field-definition snapshot.
     * Submitted mobile values are merged with existing server state before validation.
     */
    private LogSheetSubmitResult validateSubmittedFormData(LogSheet sheet, LogSheetDto dto) {
        List<FieldDefinition> fieldDefs;
        List<LogSheetEntry> serverEntries;
        if (sheet.getFieldDefinitionsSnapshot() != null) {
            fieldDefs = fieldDefinitionsService.resolveForEntries(sheet, List.of());
            if (sheet.getEntrySchema() == null && fieldDefs.isEmpty()) {
                return null;
            }
            serverEntries = logSheetEntryRepository.findByLogSheetId(sheet.getId());
        } else {
            serverEntries = logSheetEntryRepository.findByLogSheetId(sheet.getId());
            fieldDefs = fieldDefinitionsService.resolveForEntries(sheet, serverEntries);
            if (sheet.getEntrySchema() == null && fieldDefs.isEmpty()) {
                return null;
            }
        }

        Map<Long, Map<String, Object>> submittedByAsset = new HashMap<>();
        if (dto.getEntries() != null) {
            for (LogSheetEntryDto entryDto : dto.getEntries()) {
                if (entryDto.getAssetId() != null && entryDto.getFormData() != null) {
                    submittedByAsset.put(entryDto.getAssetId(), entryDto.getFormData());
                }
            }
        }

        List<String> errors = new ArrayList<>();
        Map<Long, String> assetCodes = assetCodesById(serverEntries);
        for (LogSheetEntry entry : serverEntries) {
            Map<String, Object> formData = entry.getFormData();
            Map<String, Object> submitted = submittedByAsset.get(entry.getAssetId());
            if (submitted != null) {
                formData = submitted;
            }
            List<FieldDefinition> entryDefs = LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, fieldDefs);
            List<ValidationIssue> issues = FormDataValidationSupport.validateFilledEntry(formData, entryDefs);
            String message = FormDataValidationSupport.formatIssues(
                    entry.getAssetId(),
                    entry.getAssetName(),
                    assetCodes.get(entry.getAssetId()),
                    issues);
            if (message != null) {
                errors.add(message);
            }
        }
        if (errors.isEmpty()) {
            return null;
        }
        // VALIDATION_ERROR rather than a plain ERROR: this is the only submit rejection an
        // operator can actually fix, by editing the values. The app uses the distinction to
        // offer "correct and resubmit" for this case alone — a deleted sheet or an asset
        // mismatch is supervisor territory, and offering the same control there would imply a
        // power the operator does not have. Older clients fall through to their default branch
        // and still show the message, so the new value is backward compatible.
        return new LogSheetSubmitResult(
                dto.getLocalId(),
                sheet.getId(),
                String.join(" | ", errors),
                "VALIDATION_ERROR");
    }

    private static String unknownIssuedKey(LogSheet sheet, Long assetId, Map<String, Object> answers) {
        if (sheet.getEntrySchema() == null || answers == null || answers.isEmpty()) return null;
        if (!sheet.getEntrySchema().byAsset().containsKey(String.valueOf(assetId))) {
            // Existing membership validation reports a foreign asset separately.
            return null;
        }
        var allowed = sheet.getEntrySchema().fields(assetId).stream()
                .map(com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot::getKey).collect(Collectors.toSet());
        for (String key : answers.keySet()) {
            if (!allowed.contains(key)) return "Parameter not issued: " + assetId + " / " + key;
        }
        return null;
    }

    private static String unknownIssuedKey(LogSheet sheet, List<LogSheetEntryDto> entries) {
        if (sheet.getEntrySchema() == null || entries == null) return null;
        for (var entry : entries) {
            String unknown = unknownIssuedKey(sheet, entry.getAssetId(), entry.getFormData());
            if (unknown != null) return unknown;
        }
        return null;
    }

    /** Updates form data for matching assets only; never adds or removes log-sheet rows.
     *  Asset metadata (name, class, NFC, sub-function) is server-authoritative and ignored from the client.
     *  Unknown formData keys (not in the sheet field-definition schema) are stripped before save. */
    private void mergeMobileEntryUpdates(LogSheet sheet, List<LogSheetEntryDto> entryDtos, Long actorUserId) {
        if (entryDtos == null || entryDtos.isEmpty()) {
            return;
        }

        List<LogSheetEntry> serverEntries = logSheetEntryRepository.findByLogSheetId(sheet.getId());
        Map<Long, LogSheetEntry> byAssetId = serverEntries.stream()
                .filter(entry -> entry.getAssetId() != null)
                .collect(Collectors.toMap(LogSheetEntry::getAssetId, entry -> entry, (left, right) -> left));
        List<FieldDefinition> fieldDefs = resolveFieldDefinitions(sheet, serverEntries);

        long now = System.currentTimeMillis();
        for (LogSheetEntryDto dto : entryDtos) {
            Long assetId = dto.getAssetId();
            if (assetId == null) {
                continue;
            }
            LogSheetEntry entry = byAssetId.get(assetId);
            if (entry == null) {
                continue;
            }

            if (dto.getFormData() != null) {
                List<FieldDefinition> entryDefs = LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, fieldDefs);
                Map<String, Object> previousFormData = entry.getFormData();
                // Signatures are stamped here, before the comparison below: an unchanged drawing
                // keeps its stamp byte for byte, so a resubmit compares equal and neither writes a
                // revision nor moves authorship (roadmap §32, AGENTS.md #20). The signer is the
                // session's user, never a value from the payload.
                // Lookup answers too (roadmap §31): the list's label and the verdict, and an
                // unchanged answer carried over as stored — so the same comparison holds.
                Map<String, Object> formData = SignatureValues.stamp(
                        lookupAnswerService.stamp(storableFormData(dto.getFormData(), entryDefs),
                                previousFormData, entryDefs),
                        previousFormData, entryDefs, actorUserId, now);
                boolean hadData = hasEntryFormData(previousFormData);

                // A device may not blank an answer it has never seen. See the method's javadoc:
                // this is the one conflict the merge refuses to resolve by last-writer-wins,
                // because the loser is destroyed rather than superseded.
                if (wouldBlankUnseenAnswer(dto, entry, formData, hadData)) {
                    log.warn("Ignored blank entry from a stale device — sheet {} asset {} keeps "
                                    + "its stored answer (device base createdAt={}/updatedAt={}, "
                                    + "server createdAt={}/updatedAt={}, actor={})",
                            sheet.getId(), assetId, dto.getCreatedAt(), dto.getUpdatedAt(),
                            entry.getCreatedAt(), entry.getUpdatedAt(), actorUserId);
                    continue;
                }
                // A mobile submit always resends every entry currently on the device, including
                // ones the submitter never opened (e.g. another operator's already-filled asset
                // from before a reassignment) — storableFormData ends up byte-for-byte the
                // same as what's already stored for those. Only attribute authorship when this
                // submit actually changes the value, so re-submitting an unchanged sheet cannot
                // silently reassign someone else's reading to the current submitter/method
                // (AGENTS.md gotcha #20).
                boolean formDataChanged = !Objects.equals(previousFormData, formData);
                // Before the mutation, while the entry still holds what is about to be lost.
                // Gated on the same `formDataChanged` that decides re-attribution below, so an
                // entry can never change hands without its previous reading being kept — and a
                // resubmit that changes nothing can never manufacture a history row.
                if (formDataChanged) {
                    revisionService.recordSupersededValue(
                            entry, sheet, actorUserId, ActionSource.MOBILE, now);
                }
                entry.setFormData(formData);
                // Severity must be recomputed on every write, not only when the value changed:
                // a resubmit of the same values against a re-snapshotted sheet, or a clear,
                // both have to leave the flag consistent with what is actually stored.
                EntrySeverityEvaluator.apply(entry, entryDefs);
                if (rateOfChangeApplier != null) {
                    long before = dto.getUpdatedAt() != null ? dto.getUpdatedAt() : now;
                    rateOfChangeApplier.apply(entry, entryDefs, before);
                }
                if (hasEntryFormData(formData)) {
                    if (dto.getCreatedAt() != null) {
                        if (entry.getCreatedAt() == null) {
                            entry.setCreatedAt(dto.getCreatedAt());
                        }
                    } else if (!hadData && entry.getCreatedAt() == null) {
                        entry.setCreatedAt(now);
                    }
                    if (dto.getUpdatedAt() != null) {
                        entry.setUpdatedAt(dto.getUpdatedAt());
                    } else if (hadData || entry.getCreatedAt() != null) {
                        entry.setUpdatedAt(now);
                    }
                    if (formDataChanged) {
                        entry.setEntrySource(reportedEntrySource(dto));
                        entry.setFilledByUserId(actorUserId);
                    }
                }
            } else {
                if (dto.getCreatedAt() != null && entry.getCreatedAt() == null) {
                    entry.setCreatedAt(dto.getCreatedAt());
                }
                if (dto.getUpdatedAt() != null) {
                    entry.setUpdatedAt(dto.getUpdatedAt());
                }
            }
            logSheetEntryRepository.save(entry);
        }
    }

    // ---------------------------------------------------------------- mobile progress

    /**
     * Statuses a progress push may be accepted against.
     *
     * <p>Narrower than {@link #COMPLETABLE_STATUSES} on both ends, and each omission is a
     * decision. {@code PENDING} is out because a pool sheet has no assignee and progress
     * requires one — {@code release} clears both together, so "PENDING and assigned to me" does
     * not exist. {@code EXPIRED} is out because expiry is exactly the signal that the round's
     * window has closed; a completion may still arrive afterwards and be judged on its device
     * time, but a live report about work still in progress cannot be about a window that has
     * already shut.
     */
    static final List<LogSheetStatus> OPEN_FOR_PROGRESS_STATUSES = List.of(
            LogSheetStatus.ASSIGNED,
            LogSheetStatus.IN_PROGRESS);

    /** {@code log_sheets.draft_source} for a push from a tablet. */
    private static final String DRAFT_SOURCE_MOBILE = "MOBILE";

    /** {@code log_sheets.draft_source} for the panel's «ذخیره پیش‌نویس». */
    private static final String DRAFT_SOURCE_WEB = "WEB";

    /**
     * Partial values from rounds still being walked.
     *
     * <p><b>What this is for.</b> A tablet used to push completions and nothing else, so a round
     * was invisible to the server for its whole duration: twenty assets filled in the first hour,
     * the device online the entire time, and a supervisor looking at the sheet saw no data at all.
     * If the sheet then changed hands, the next operator started from an empty form and re-walked
     * ground already covered. This endpoint is what makes progress visible while it is being made,
     * and what makes a handover carry the first operator's work with it.
     *
     * <p><b>What it deliberately is not.</b> Not a completion, and nothing here may become one.
     * It writes no {@code COMPLETE}/{@code SUBMIT} action row, raises no asset status request —
     * completing a round <em>proposes</em> an asset's new state, and a round in progress proposes
     * nothing — and records no void submission when it is refused. A rejected progress push loses
     * nothing: the operator's work is still on the device, still theirs, and still deliverable
     * through the ordinary submit path.
     *
     * <p><b>Idempotency is by value, not by key.</b> There is no {@code clientActionId}: progress
     * is meant to be re-sent, and a unique action key would answer the second push
     * {@code DUPLICATE} and quietly stop the supervisor's view from advancing. Re-sending values
     * the server already holds simply changes nothing — {@code formDataChanged} is false, so no
     * authorship moves and no revision row is written.
     *
     * <p>One transaction per item, like the submit batch — see {@link #submitBatch} for why the
     * boundary is there and not around the loop — and capped by the same
     * {@code app.sync.batch-max-items}.
     */
    public List<LogSheetProgressResult> saveProgressBatch(List<LogSheetProgressItem> items) {
        List<LogSheetProgressResult> results = new ArrayList<>();
        if (items == null) return results;
        if (items.size() > batchMaxItems) {
            throw new IllegalArgumentException(
                    "Batch has " + items.size() + " items; maximum allowed is " + batchMaxItems + ".");
        }
        for (LogSheetProgressItem item : items) {
            results.add(saveProgressOneIsolated(item));
        }
        return results;
    }

    private LogSheetProgressResult saveProgressOne(LogSheetProgressItem item) {
        Long serverId = item.getServerId() != null ? item.getServerId() : item.getId();
        if (serverId == null) {
            return progressResult(item, null, "Log sheet server id was not provided.", "ERROR", null);
        }
        LogSheet sheet = logSheetRepository.findById(serverId).orElse(null);
        if (sheet == null) {
            return progressResult(item, serverId, "Log sheet not found on server.", "ERROR", null);
        }

        // Nothing to report is not a failure. The device should not have pushed, but answering
        // ERROR would park the row, and answering SAVED would move a "last seen" stamp on the
        // strength of an empty payload — which is worse, because the supervisor would read it as
        // fresh work having arrived.
        //
        // "Nothing" now means neither an edited asset NOR an answer to the round's own questions.
        // A round can be walked and reported with no asset touched at all — the operator answers
        // «آیا همه لوله‌ها بازدید شد؟» first — and reading only `entries` here would have
        // dropped that answer and told the device everything was fine.
        boolean hasEntries = item.getEntries() != null && !item.getEntries().isEmpty();
        if (!hasEntries && item.getSheetFormData() == null) {
            return progressResult(item, serverId, null, "NO_CHANGE", null);
        }

        Long currentUserId = SecurityUtils.currentUserId();
        long now = System.currentTimeMillis();

        String unknownKey = sheet.getEntrySchema() != null && hasClaimOn(sheet, currentUserId)
                ? unknownIssuedKey(sheet, item.getEntries()) : null;
        if (unknownKey != null) return progressResult(item, serverId, unknownKey, "VALIDATION_ERROR", null);

        LogSheetProgressResult refusal = refuseProgressIfNotOpenForThisActor(item, sheet, currentUserId, now);
        if (refusal != null) {
            return "EXPIRED".equals(refusal.getOutcome())
                    ? keepLateProgress(item, sheet, currentUserId, now)
                    : refusal;
        }

        String foreign = foreignAssetMessage(item.getEntries(), serverId);
        if (foreign != null) {
            return progressResult(item, serverId, foreign, "ERROR", null);
        }

        LogSheetProgressResult invalid = validateProgressFormData(item, sheet, serverId);
        if (invalid != null) {
            return invalid;
        }

        LogSheetProgressResult invalidSheetForm = validateProgressSheetForm(item, sheet, serverId);
        if (invalidSheetForm != null) {
            return invalidSheetForm;
        }

        // Claim the progress stamp first, exactly as the completion path claims SUBMITTED first:
        // a takeover, reassign, release or cancel can land in the middle of a push that runs on a
        // timer, and values written after ownership moved would put a departed operator's
        // readings onto somebody else's round with no trace.
        // Finding 18f. The pre-read is kept as a filter — it is free, and it is false for every
        // push after the first — but what *decides* the START row is the row count below, so two
        // devices signed in as the same operator cannot both claim to be first. The claim runs
        // before the progress update because that update's own CASE would otherwise have set
        // started_at already and left nothing to claim. If the claim wins and the update then
        // loses (a takeover landing in between), started_at is set by a push that was refused —
        // a microsecond window, and started_at means "when this round was first worked on", which
        // it was.
        boolean claimedFirstReport = sheet.getStartedAt() == null
                && logSheetRepository.claimFirstProgressReport(
                        serverId, currentUserId, now, OPEN_FOR_PROGRESS_STATUSES) == 1;
        int updated = logSheetRepository.markProgressIfStillOwned(
                serverId, currentUserId, now, DRAFT_SOURCE_MOBILE, item.getOperatorName(),
                LogSheetStatus.IN_PROGRESS, OPEN_FOR_PROGRESS_STATUSES);
        if (updated == 0) {
            return resolveFailedProgress(item, serverId, currentUserId, now);
        }

        // One START row, the first time a round reports anything, and never again.
        //
        // `LogSheetActionType.START` has existed since the beginning and nothing wrote it: the
        // documented state machine says "start (first draft save)", and until now a tablet made
        // no draft save the server could see. So a sheet's history jumped from CLAIM straight to
        // COMPLETE, with hours in between and nothing to say when the operator actually began.
        //
        // Emphatically not one row per push. A round reports on a timer for as long as somebody
        // is walking it; a row per report would bury the eleven transitions that matter under
        // hundreds that do not. `started_at` was null before the update above, so this is
        // precisely the first one — and the update is what makes that read atomic.
        if (claimedFirstReport) {
            actionLogger.record(serverId, LogSheetActionType.START, ActionSource.MOBILE,
                    currentUserId, null, null, now, null);
        }

        // Re-read: the update above is a bulk JPQL modification with clearAutomatically, so the
        // instance loaded before it is detached and still says ASSIGNED. The merge stamps the
        // sheet's status onto any revision row it writes, and that has to be the status the sheet
        // is actually in.
        LogSheet fresh = require(serverId);
        mergeMobileEntryUpdates(fresh, item.getEntries(), currentUserId);
        // A correction made in the field is still a correction, so this keeps what it replaces
        // exactly as the web panel does. What it does not do is apply the required check — see
        // validateProgressSheetForm.
        if (applyMobileSheetFormValues(fresh, item.getSheetFormData(), currentUserId, now)) {
            logSheetRepository.save(fresh);
        }
        businessEventLogger.logSheetProgressSaved(serverId, currentUserId,
                item.getEntries() == null ? 0 : item.getEntries().size());
        return progressResult(item, serverId, null, "SAVED", now);
    }

    /**
     * Why this push cannot be accepted, or {@code null}.
     *
     * <p>Ordered most-specific first, because the operator is holding the tablet and the
     * difference between "the supervisor cancelled this round" and "somebody else has it now"
     * decides what they do next. The atomic update re-checks all of it; this exists to name the
     * reason rather than to decide it.
     */
    private LogSheetProgressResult refuseProgressIfNotOpenForThisActor(
            LogSheetProgressItem item, LogSheet sheet, Long currentUserId, long now) {
        Long serverId = sheet.getId();
        if (sheet.getStatus() == LogSheetStatus.CANCELLED) {
            return progressResult(item, serverId, "This log sheet was cancelled.", "CANCELLED", null);
        }
        if ((sheet.getStatus() != null && sheet.getStatus().isCompleted())
                || sheet.getStatus() == LogSheetStatus.VOIDED) {
            return progressResult(item, serverId,
                    "This log sheet was already completed by someone else.", "SUPERSEDED", null);
        }
        // Stricter than the submit path, which lets a plant-wide actor complete a sheet they do
        // not hold. Progress publishes unfinished work under the assignee's name and stamps
        // draft_saved_by_user_id with it, so "I am the person walking this round" is the whole
        // precondition. Anyone who wants the round has an action for taking it over, and taking
        // it over is the honest thing to record.
        if (currentUserId == null || !currentUserId.equals(sheet.getAssigneeUserId())) {
            return progressResult(item, serverId,
                    "This log sheet is no longer assigned to you.", "SUPERSEDED", null);
        }
        if (sheet.getStatus() == LogSheetStatus.EXPIRED
                || (sheet.getDueAt() != null && sheet.getDueAt() < now)) {
            // Not applied — a live report cannot belong to an earlier moment — but the caller
            // keeps it (keepLateProgress, issue B-02): an operator who walked thirty of forty
            // assets offline and reconnects after the deadline has no completion to send, and
            // before V25 these readings then existed only on the tablet.
            return progressResult(item, serverId,
                    "This log sheet completion deadline has passed.", "EXPIRED", null);
        }
        if (!OPEN_FOR_PROGRESS_STATUSES.contains(sheet.getStatus())) {
            return progressResult(item, serverId,
                    "This log sheet is not open for progress updates.", "SUPERSEDED", null);
        }
        return null;
    }

    /**
     * Validates the answers a progress push carries, and nothing about the ones it does not.
     *
     * <p>{@code validatePartialEntry} rather than {@code validateFilledEntry}: a round in
     * progress is incomplete by definition, so judging it against "every required field is
     * present" would refuse every push until the last one. What is still checked is the shape of
     * the answers that are there — a number that is not a number, a select value outside its
     * options — because those would be refused at submit anyway, and letting them into
     * {@code form_data} early would show the supervisor a value the final submission then throws
     * out.
     *
     * <p>Judged against the sheet's own frozen snapshot, like every other validation here.
     */
    private LogSheetProgressResult validateProgressFormData(LogSheetProgressItem item,
                                                            LogSheet sheet,
                                                            Long serverId) {
        List<LogSheetEntry> serverEntries = logSheetEntryRepository.findByLogSheetId(serverId);
        List<FieldDefinition> fieldDefs = resolveFieldDefinitions(sheet, serverEntries);
        if (sheet.getEntrySchema() == null && fieldDefs.isEmpty()) {
            return null;
        }
        Map<Long, LogSheetEntry> byAssetId = serverEntries.stream()
                .filter(e -> e.getAssetId() != null)
                .collect(Collectors.toMap(LogSheetEntry::getAssetId, e -> e, (left, right) -> left));
        Map<Long, String> assetCodes = assetCodesById(serverEntries);

        List<String> errors = new ArrayList<>();
        for (LogSheetEntryDto dto : item.getEntries() == null ? List.<LogSheetEntryDto>of() : item.getEntries()) {
            LogSheetEntry entry = dto.getAssetId() == null ? null : byAssetId.get(dto.getAssetId());
            if (entry == null || dto.getFormData() == null) {
                continue;
            }
            List<FieldDefinition> entryDefs = LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, fieldDefs);
            List<ValidationIssue> issues =
                    FormDataValidationSupport.validatePartialEntry(dto.getFormData(), entryDefs);
            String message = FormDataValidationSupport.formatIssues(
                    entry.getAssetId(), entry.getAssetName(), assetCodes.get(entry.getAssetId()), issues);
            if (message != null) {
                errors.add(message);
            }
        }
        if (errors.isEmpty()) {
            return null;
        }
        return progressResult(item, serverId, String.join(" | ", errors), "VALIDATION_ERROR", null);
    }

    /** Names what won the race after {@code markProgressIfStillOwned} matched no row. */
    private LogSheetProgressResult resolveFailedProgress(LogSheetProgressItem item, Long serverId,
                                                         Long currentUserId, long now) {
        LogSheet fresh = logSheetRepository.findById(serverId).orElse(null);
        if (fresh == null) {
            return progressResult(item, serverId, "Log sheet not found on server.", "ERROR", null);
        }
        LogSheetProgressResult refusal =
                refuseProgressIfNotOpenForThisActor(item, fresh, currentUserId, now);
        if (refusal != null) {
            return "EXPIRED".equals(refusal.getOutcome())
                    ? keepLateProgress(item, fresh, currentUserId, now)
                    : refusal;
        }
        // Nothing in the WHERE clause is left to have failed except the deadline moving under us.
        // Kept rather than dropped, for the same reason as the refusal above (issue B-02).
        return keepLateProgress(item, fresh, currentUserId, now);
    }

    private LogSheetProgressResult progressResult(LogSheetProgressItem item, Long serverId,
                                                  String error, String outcome, Long savedAt) {
        return new LogSheetProgressResult(item.getLocalId(), serverId, error, outcome, savedAt);
    }

    // ---------------------------------------------------------------- web completion

    /** Saves entry values as draft without final submission. */
    @Transactional
    public LogSheet saveDraftFromWeb(Long sheetId, Map<String, Map<String, Object>> entryValues) {
        return saveDraftFromWeb(sheetId, entryValues, null, null);
    }

    @Transactional
    public LogSheet saveDraftFromWeb(Long sheetId, Map<String, Map<String, Object>> entryValues, String notes) {
        return saveDraftFromWeb(sheetId, entryValues, notes, null);
    }

    /**
     * @param sheetValues the round's own answers, or {@code null} when this save did not
     *                    carry them. Null is "not submitted", never "cleared" — the same
     *                    contract {@code notes} has, and what lets the per-asset dialog save
     *                    one asset without touching anything else on the sheet.
     */
    @Transactional
    public LogSheet saveDraftFromWeb(Long sheetId, Map<String, Map<String, Object>> entryValues,
                                     String notes, Map<String, Object> sheetValues) {
        return saveDraftFromWeb(sheetId, entryValues, notes, sheetValues, false);
    }

    /**
     * @param enforceRequiredQuestions whether an unanswered <b>required</b> round-level question
     *        refuses this save.
     *
     *        <p><b>True on exactly one path: the round-level form's own save button.</b> That is
     *        where the operator is looking at those questions and nothing else, so refusing is a
     *        correction they can make on the spot.
     *
     *        <p>It is false everywhere else — the whole-form draft, the completion, and every
     *        mobile path — and that is the decision, not an omission. A required question must
     *        never be able to hold up delivered work: an older tablet that does not know the
     *        round-level form would never answer one, and the operator would be standing at the
     *        equipment with a refused submit and nothing they could do about it. The rollout
     *        constraint roadmap §22a warns about is removed by this rule rather than managed.
     */
    @Transactional
    public LogSheet saveDraftFromWeb(Long sheetId, Map<String, Map<String, Object>> entryValues,
                                     String notes, Map<String, Object> sheetValues,
                                     boolean enforceRequiredQuestions) {
        LogSheet sheet = requireOpenSheetForWeb(sheetId);
        assertWebCompletionAccess(sheet);
        entryValues = normaliseWebEntryValues(sheet, entryValues);
        sheetValues = normaliseWebSheetFormValues(sheet, sheetValues);
        // Refused before anything is written, like the completion path: a malformed answer
        // that reached storage would be rejected on the next submit anyway, and the operator
        // would have been told it was saved.
        validateWebSheetFormData(sheet, sheetValues, enforceRequiredQuestions);
        applyWebEntryValues(sheet, entryValues);
        applyWebSheetFormValues(sheet, sheetValues);
        applyWebNotes(sheet, notes);
        long now = System.currentTimeMillis();
        sheet.setDraftSavedAt(now);
        // Who saved it and from where. `draft_saved_at` has had two writers since V5 — this and
        // a tablet's progress push — so the sheet's page can no longer say "a draft was saved"
        // and leave the reader to guess which surface it came from.
        sheet.setDraftSavedByUserId(SecurityUtils.currentUserId());
        sheet.setDraftSource(DRAFT_SOURCE_WEB);
        sheet.setUpdatedAt(now);
        return logSheetRepository.save(sheet);
    }

    /**
     * Final submission from the server web UI (supervisor who claimed the sheet, or admin).
     */
    @Transactional
    public LogSheet completeFromWeb(Long sheetId, Map<String, Map<String, Object>> entryValues) {
        return completeFromWeb(sheetId, entryValues, null, null);
    }

    @Transactional
    public LogSheet completeFromWeb(Long sheetId, Map<String, Map<String, Object>> entryValues, String notes) {
        return completeFromWeb(sheetId, entryValues, notes, null);
    }

    @Transactional
    public LogSheet completeFromWeb(Long sheetId, Map<String, Map<String, Object>> entryValues,
                                    String notes, Map<String, Object> sheetValues) {
        LogSheet sheet = requireOpenSheetForWeb(sheetId);
        assertWebCompletionAccess(sheet);
        // Before validation, not after: validation judges the value it is given, and the web
        // form's coordinate arrives as two raw strings that only become a coordinate once
        // paired. Normalising afterwards meant every location field — including empty ones —
        // was rejected as "not a valid lat/lng".
        entryValues = normaliseWebEntryValues(sheet, entryValues);
        sheetValues = normaliseWebSheetFormValues(sheet, sheetValues);
        validateWebFormData(sheet, entryValues);
        // `false`: a required round-level question never blocks a completion. See the parameter
        // on saveDraftFromWeb for why that is the rule rather than an oversight.
        validateWebSheetFormData(sheet, sheetValues, false);

        long now = System.currentTimeMillis();
        // Claim SUBMITTED first so a losing concurrent complete cannot flush entry formData.
        // Whoever cannot complete an unassigned sheet must still be the assignee at UPDATE time
        // (takeover/reassign race).
        if (!tryApplyCompletion(sheet, SecurityUtils.currentUserId(), now, now, now, null, null, ActionSource.WEB, null, null, false,
                !SecurityUtils.hasCapability(Capabilities.LOGSHEET_COMPLETE_WEB_ANY))) {
            throw new IllegalStateException("This log sheet cannot be completed.");
        }
        // A web completion is on the server's clock: clear any clock note an earlier tablet
        // completion left before a supervisor reopened the round (V28).
        logSheetRepository.recordCompletionClock(sheetId, null, null);
        applyWebEntryValues(sheet, entryValues);
        assetStatusRequestService.raiseFromCompletedSheet(sheet, SecurityUtils.currentUserId());
        alarmQueue.request(sheetId, "COMPLETED");
        LogSheet fresh = require(sheetId);
        // Both read `fresh` rather than `sheet`: tryApplyCompletion moved the row through a
        // conditional UPDATE, so the instance above is stale on exactly the columns that
        // decide whether this is still the same round.
        boolean touched = applyWebNotes(fresh, notes);
        touched |= applyWebSheetFormValues(fresh, sheetValues);
        if (touched) {
            logSheetRepository.save(fresh);
        }
        return require(sheetId);
    }

    /**
     * Marks a sheet EXPIRED only if it is still open and overdue.
     * @return {@code true} when this call won the expiry update
     */
    @Transactional
    public boolean tryExpireOverdue(Long sheetId, long now) {
        int updated = logSheetRepository.expireIfStillOpenAndOverdue(
                sheetId, now, LogSheetStatus.EXPIRED, OPEN_FOR_EXPIRY_STATUSES);
        if (updated == 0) {
            return false;
        }
        LogSheet sheet = logSheetRepository.findById(sheetId).orElse(null);
        Long assignee = sheet != null ? sheet.getAssigneeUserId() : null;
        actionLogger.record(sheetId, LogSheetActionType.EXPIRE, ActionSource.SERVER,
                null, assignee, null, now, null);
        businessEventLogger.logSheetExpired(sheetId);
        return true;
    }

    private LogSheet requireOpenSheetForWeb(Long sheetId) {
        LogSheet sheet = logSheetRepository.findById(sheetId)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet not found."));
        if (sheet.getStatus() != null && sheet.getStatus().isTerminal()) {
            throw new IllegalStateException(
                    sheet.getStatus().isCompleted()
                            ? "This log sheet is already completed."
                            : "This log sheet cannot be edited.");
        }
        long now = System.currentTimeMillis();
        if (sheet.getDueAt() != null && now > sheet.getDueAt()) {
            throw new IllegalStateException("This log sheet completion deadline has passed.");
        }
        return sheet;
    }

    private void assertWebCompletionAccess(LogSheet sheet) {
        if (SecurityUtils.hasCapability(Capabilities.LOGSHEET_COMPLETE_WEB_ANY)) {
            return;
        }
        Long userId = SecurityUtils.currentUserId();
        boolean isAssignee = userId != null && userId.equals(sheet.getAssigneeUserId());
        if (!isAssignee) {
            throw new AccessDeniedException("This log sheet is no longer assigned to you.");
        }
        if (SecurityUtils.hasCapability(Capabilities.LOGSHEET_COMPLETE_WEB_SELF)) {
            return;
        }
        if (scopeService.isSupervisorOf(userId, sheet.getOperationalUnitId())) {
            return;
        }
        throw new AccessDeniedException("Log sheets can only be completed in the mobile app.");
    }

    // ---------------------------------------------------------------- shared helpers

    /**
     * Atomically transitions the sheet to SUBMITTED when still completable and within due.
     * Callers must persist entry formData only after this returns {@code true}.
     * @param requireCurrentAssignee when true, UPDATE also requires {@code assigneeUserId = actorUserId}
     * @return {@code false} if a concurrent expiry/completion/ownership change already changed the row
     */
    private boolean tryApplyCompletion(LogSheet sheet, Long actorUserId, long completedAt, long submittedAt,
                                       long syncedAt, String operatorName, String syncStatus,
                                       ActionSource source, String clientActionId, String fingerprint, boolean previouslyKept,
                                       boolean requireCurrentAssignee) {
        Long expectedAssigneeUserId = null;
        if (requireCurrentAssignee) {
            if (actorUserId == null) {
                return false;
            }
            expectedAssigneeUserId = actorUserId;
        }
        int updated = logSheetRepository.submitIfStillCompletable(
                sheet.getId(),
                actorUserId,
                completedAt,
                submittedAt,
                syncedAt,
                syncStatus,
                operatorName,
                LogSheetStatus.SUBMITTED,
                COMPLETABLE_STATUSES,
                expectedAssigneeUserId);
        if (updated == 0) {
            return false;
        }
        var completion = actionLogger.record(sheet.getId(), LogSheetActionType.COMPLETE, source,
                actorUserId, null, null, completedAt, previouslyKept ? null : clientActionId);
        if (completion != null) {
            completion.setPayloadHash(fingerprint);
            if (previouslyKept) completion.setAcceptedReplayKey(clientActionId);
        }
        actionLogger.record(sheet.getId(), LogSheetActionType.SUBMIT, source,
                actorUserId, null, null, syncedAt, null);
        businessEventLogger.logSheetCompleted(sheet.getId(), actorUserId,
                source != null ? source.name() : null);
        return true;
    }

    private LogSheetSubmitResult resolveFailedCompletion(LogSheet sheet, LogSheetDto dto,
                                                         Long currentUserId, long completedAt, long now) {
        LogSheet fresh = logSheetRepository.findById(sheet.getId()).orElse(sheet);
        if (fresh.getStatus() != null && fresh.getStatus().isCompleted()) {
            String hash = VoidPayloadFingerprint.of(entriesToPayload(dto.getEntries()), dto.getSheetFormData());
            if (hash != null && actionLogger.receipt(dto.getClientActionId())
                    .filter(r -> r.getAction() == LogSheetActionType.COMPLETE && hash.equals(r.getPayloadHash())
                            && Objects.equals(r.getActorUserId(), currentUserId)
                            && Objects.equals(r.getLogSheetId(), fresh.getId())).isPresent()) {
                return new LogSheetSubmitResult(dto.getLocalId(), fresh.getId(), null, "DUPLICATE");
            }
            return voidSubmission(fresh, dto, currentUserId, completedAt, now,
                    Objects.equals(currentUserId, fresh.getCompletedByUserId()) ? "This log sheet is already completed."
                            : "This log sheet was already completed by someone else.");
        }
        // Checked before the assignee-mismatch fallback below: cancellation doesn't change the
        // assignee, so without this a cancelled sheet would otherwise fall through to the
        // generic "deadline has passed" (EXPIRED) message, which is simply wrong. The operator's
        // work is preserved as a void submission (same as the "completed by someone else" case
        // below) rather than silently discarded — the supervisor cancelled the sheet, not the
        // operator's effort, and that effort should stay visible for review.
        if (fresh.getStatus() == LogSheetStatus.CANCELLED) {
            return voidSubmission(fresh, dto, currentUserId, completedAt, now,
                    "This log sheet was cancelled.", "CANCELLED");
        }
        // Takeover / reassign / release won the ownership race while this submit was in flight.
        if (currentUserId == null || !currentUserId.equals(fresh.getAssigneeUserId())) {
            return voidSubmission(fresh, dto, currentUserId, completedAt, now,
                    "This log sheet is no longer assigned to you.");
        }
        // Issue B-01, the second place: kept like the other refusals, not dropped.
        return voidSubmission(fresh, dto, currentUserId, completedAt, now, DEADLINE_PASSED, "EXPIRED");
    }

    /**
     * A device time, unless it lies further into the server's future than the tolerance allows —
     * then the server's own {@code now} (issue B-17). Never moves a time <i>later</i>, and never
     * touches a time in the past: an old completion is legitimate offline work arriving late, and
     * a device clock running slow cannot be told from that by the server.
     */
    long notInTheFuture(long deviceTime, long now) {
        return deviceTime > now + deviceClockFutureToleranceMs ? now : deviceTime;
    }

    /**
     * What the tablet claimed as its completion time, when {@link #notInTheFuture} replaced it;
     * {@code null} when the stored time is the one the tablet sent.
     */
    private static Long reportedIfReplaced(LogSheetDto dto, long storedCompletedAt) {
        Long reported = dto.getCompletedAt() != null ? dto.getCompletedAt() : dto.getSubmittedAt();
        return reported != null && reported > storedCompletedAt ? reported : null;
    }

    /** The refusal text a late completion carries; ErrorTranslator renders it in Persian. */
    public static final String DEADLINE_PASSED = "This log sheet completion deadline has passed.";

    /** The answer for a sheet that does not exist — and for one the caller has no claim on (B-04). */
    static final String SHEET_NOT_FOUND = "Log sheet not found on server.";

    /**
     * How many <i>different</i> refused submissions one person can leave on one sheet (V26,
     * issue B-04 §2). A real operator reaches two or three — a late completion, a re-send after an
     * edit, a takeover race; past this it is a script, and the tablet still holds the readings.
     */
    public static final int MAX_KEPT_SUBMISSIONS_PER_PERSON = 5;

    /**
     * The reason stored on a late-progress row (V25, issue B-02). Distinct from every submission
     * reason so the review page can say what it is: readings of a round nobody finished, which
     * a supervisor may decide to let stand by extending the deadline.
     */
    public static final String LATE_PROGRESS_REASON = "Arrived after the deadline (unfinished round).";

    /**
     * Issue B-04, the part that has to land with B-01/B-02: a void is recorded only for somebody
     * with a claim on the sheet — they can see it (assignee, or a unit they belong to), or they
     * held it at some point. The second half is what voids exist for: an operator moved to
     * another unit while offline still has to be able to deliver what they walked.
     */
    private boolean hasClaimOn(LogSheet sheet, Long userId) {
        return logSheetAccessService.canView(sheet) || actionLogger.everHeldBy(sheet.getId(), userId);
    }

    private LogSheet require(Long sheetId) {
        return logSheetRepository.findById(sheetId)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet not found."));
    }

    /** Records a late/void submission that must not overwrite the completed sheet. */
    private LogSheetSubmitResult voidSubmission(LogSheet sheet, LogSheetDto dto, Long userId,
                                                long completedAt, long now, String reason) {
        return voidSubmission(sheet, dto, userId, completedAt, now, reason, "SUPERSEDED");
    }

    /**
     * Records a late/void submission that must not overwrite the sheet's authoritative state,
     * preserving the operator's payload for later review. {@code outcome} lets callers report a
     * more specific reason than "superseded" to the client (e.g. {@code CANCELLED}) while still
     * going through the same audit trail (always logged as {@link LogSheetActionType#SUPERSEDE} —
     * from the sheet's perspective this offline completion attempt was voided by a state change
     * that happened while the operator was offline, regardless of which one).
     */
    private LogSheetSubmitResult voidSubmission(LogSheet sheet, LogSheetDto dto, Long userId,
                                                long completedAt, long now, String reason, String outcome) {
        // Issue B-04 §1: no claim, no row. Answered exactly like a sheet that does not exist, so
        // the reply is not an oracle for which ids exist or what state they are in.
        if (!hasClaimOn(sheet, userId)) {
            return new LogSheetSubmitResult(dto.getLocalId(), sheet.getId(), SHEET_NOT_FOUND, "ERROR");
        }
        // Issue B-04 §3: a payload naming equipment the round does not have is refused, not kept
        // for a supervisor to read.
        String foreign = foreignAssetMessage(dto.getEntries(), sheet.getId());
        if (foreign != null) {
            return new LogSheetSubmitResult(dto.getLocalId(), sheet.getId(), foreign, "ERROR");
        }

        List<Map<String, Object>> payload = entriesToPayload(dto.getEntries());
        // The round's own answers travel in the same request. Kept exactly as they arrived — no
        // key filtering, no validation — under the same rule as the entries: a void must never
        // fail, because failing it turns "kept for review" back into "lost" (roadmap §34).
        Map<String, Object> sheetFormData =
                dto.getSheetFormData() == null ? null : new LinkedHashMap<>(dto.getSheetFormData());
        String fingerprint = VoidPayloadFingerprint.of(payload, sheetFormData);

        // Issue B-04 §2: the same content again is kept once; past a handful of different ones per
        // person, the refusal is answered without keeping it (the tablet still holds the readings
        // and counts the round as undelivered).
        Optional<LogSheetVoidSubmission> identical = fingerprint == null ? Optional.empty()
                : voidSubmissionRepository.findFirstByLogSheetIdAndSubmittedByUserIdAndPayloadHashAndLateProgressFalse(
                        sheet.getId(), userId, fingerprint);
        if (identical.isPresent()) {
            identical.get().setSyncedAt(now);
            voidSubmissionRepository.save(identical.get());
            return keptResult(dto, sheet, reason, outcome);
        }
        if (voidSubmissionRepository.countByLogSheetIdAndSubmittedByUserIdAndLateProgressFalse(sheet.getId(), userId)
                >= MAX_KEPT_SUBMISSIONS_PER_PERSON) {
            // Said explicitly, not left out: a SUPERSEDED or CANCELLED answer has meant "kept" since
            // V14, so a tablet reading only the outcome would believe the server holds these
            // readings — and might purge its own copy (PWA issue P-05).
            return new LogSheetSubmitResult(dto.getLocalId(), sheet.getId(), reason, outcome, Boolean.FALSE);
        }

        LogSheetVoidSubmission kept = new LogSheetVoidSubmission();
        kept.setLogSheetId(sheet.getId());
        kept.setSubmittedByUserId(userId);
        kept.setCompletedAt(completedAt);
        kept.setCompletedAtReported(reportedIfReplaced(dto, completedAt));
        kept.setClientClockOffsetMs(dto.getClientClockOffsetMs());
        kept.setSyncedAt(now);
        kept.setReason(reason);
        kept.setPayload(payload);
        kept.setSheetFormData(sheetFormData);
        kept.setPayloadHash(fingerprint);
        voidSubmissionRepository.save(kept);

        // A key some other action already carries (anybody's) is not recorded again.
        String key = actionLogger.keyTaken(dto.getClientActionId()) ? null : dto.getClientActionId();
        var refusal = actionLogger.record(sheet.getId(), LogSheetActionType.SUPERSEDE, ActionSource.MOBILE,
                userId, null, null, completedAt, key);
        if (refusal != null) refusal.setPayloadHash(fingerprint);
        return keptResult(dto, sheet, reason, outcome);
    }

    private static LogSheetSubmitResult keptResult(LogSheetDto dto, LogSheet sheet, String reason, String outcome) {
        return new LogSheetSubmitResult(dto.getLocalId(), sheet.getId(), reason, outcome, Boolean.TRUE);
    }

    /**
     * Issue B-02: readings of an unfinished round that arrived after its deadline are still not
     * applied — the round's state at expiry is what reports read — but they are no longer lost.
     *
     * <p>One row per (sheet, operator), updated in place: a progress push has no idempotency key
     * and is re-sent by design, and a re-send carries only what changed since, so the payload is
     * <b>merged by asset</b> (a newer reading of an asset replaces the older one; assets the push
     * does not mention keep theirs) and the round's own answers are merged by key. V25's partial
     * unique index makes the one-row rule hold under a race; the losing push gets ERROR from its
     * per-item transaction and the device retries it on the next pass, when it finds the row.
     *
     * <p>Only reached for the sheet's current assignee — {@code refuseProgressIfNotOpenForThisActor}
     * answers SUPERSEDED to anyone else before EXPIRED — so B-04's claim rule holds by construction.
     */
    private LogSheetProgressResult keepLateProgress(LogSheetProgressItem item, LogSheet sheet,
                                                    Long userId, long now) {
        Long serverId = sheet.getId();
        // Bounded like any submission (B-04 §3): assets the round does not have are refused, not
        // stored for a supervisor to read.
        String foreign = foreignAssetMessage(item.getEntries(), serverId);
        if (foreign != null) {
            return progressResult(item, serverId, foreign, "ERROR", null);
        }
        LogSheetVoidSubmission row = voidSubmissionRepository
                .findFirstByLogSheetIdAndSubmittedByUserIdAndLateProgressTrue(serverId, userId)
                .orElse(null);
        boolean created = row == null;
        if (created) {
            row = new LogSheetVoidSubmission();
            row.setLogSheetId(serverId);
            row.setSubmittedByUserId(userId);
            row.setLateProgress(true);
            row.setReason(LATE_PROGRESS_REASON);
        }

        Map<String, Map<String, Object>> byAsset = new LinkedHashMap<>();
        if (row.getPayload() != null) {
            for (Map<String, Object> element : row.getPayload()) {
                byAsset.put(String.valueOf(element.get("assetId")), element);
            }
        }
        for (Map<String, Object> element : entriesToPayload(item.getEntries())) {
            byAsset.put(String.valueOf(element.get("assetId")), element);
        }
        row.setPayload(new ArrayList<>(byAsset.values()));

        if (item.getSheetFormData() != null) {
            Map<String, Object> answers = row.getSheetFormData() == null
                    ? new LinkedHashMap<>() : new LinkedHashMap<>(row.getSheetFormData());
            answers.putAll(item.getSheetFormData());
            row.setSheetFormData(answers);
        }

        // "When were these readings taken" is the question the supervisor deciding on an
        // extension has; the latest device edit time among them answers it.
        Long latestReading = row.getCompletedAt();
        for (LogSheetEntryDto entry : item.getEntries() == null ? List.<LogSheetEntryDto>of() : item.getEntries()) {
            Long at = entry.getUpdatedAt();
            if (at != null && (latestReading == null || at > latestReading)) {
                latestReading = at;
            }
        }
        row.setCompletedAt(latestReading);
        row.setSyncedAt(now);
        voidSubmissionRepository.saveAndFlush(row);

        if (created) {
            // One history row when the readings first arrive, never one per re-send.
            actionLogger.record(serverId, LogSheetActionType.SUPERSEDE, ActionSource.MOBILE,
                    userId, null, null, now, null);
        }
        return new LogSheetProgressResult(item.getLocalId(), serverId, DEADLINE_PASSED, "EXPIRED", now, Boolean.TRUE);
    }

    private void validateWebFormData(LogSheet sheet, Map<String, Map<String, Object>> entryValues) {
        List<LogSheetEntry> entries = logSheetEntryRepository.findByLogSheetId(sheet.getId());
        List<FieldDefinition> fieldDefs = fieldDefinitionsService.resolveForEntries(sheet, entries);
        if (sheet.getEntrySchema() == null && fieldDefs.isEmpty()) {
            return;
        }

        List<String> errors = new ArrayList<>();
        Map<Long, String> assetCodes = assetCodesById(entries);
        for (LogSheetEntry entry : entries) {
            Map<String, Object> formData = entry.getFormData();
            if (entryValues != null) {
                Map<String, Object> submitted = entryValues.get(String.valueOf(entry.getId()));
                if (submitted != null) {
                    formData = submitted;
                }
            }
            List<FieldDefinition> entryDefs = LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, fieldDefs);
            List<ValidationIssue> issues = FormDataValidationSupport.validateFilledEntry(formData, entryDefs);
            String message = FormDataValidationSupport.formatIssues(
                    entry.getAssetId(),
                    entry.getAssetName(),
                    assetCodes.get(entry.getAssetId()),
                    issues);
            if (message != null) {
                errors.add(message);
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join(" | ", errors));
        }
    }

    /**
     * The round's own answers from a tablet's final submission.
     *
     * <p><b>Required questions are deliberately not checked here.</b> This is the last request a
     * walked round ever makes: the operator is standing in the plant, possibly offline, with a
     * day's readings in the queue, and refusing the whole submission over an unanswered
     * round-level question would strand all of it. The value of a required question is that the
     * person filling the form is told while they are filling it — which is what the round-level
     * form's own save button does — not that delivered work is held hostage to it.
     *
     * <p>So the rule has exactly one enforcement point: {@code POST
     * /log-sheets/{id}/sheet-form/draft} on the web, the one request a person makes
     * <em>in order to</em> answer these questions.
     * Every other path — the web draft, the web completion, this submission and the progress
     * push — checks the shape of what is there and nothing about what is missing.
     *
     * <p>{@code VALIDATION_ERROR} rather than {@code ERROR}, like the per-asset twin: this is a
     * rejection the operator can act on by editing a value, and the app offers "correct and
     * resubmit" for that outcome alone.
     */
    private LogSheetSubmitResult validateSubmittedSheetForm(LogSheet sheet, LogSheetDto dto) {
        if (dto.getSheetFormData() == null) {
            return null;
        }
        String message = sheetFieldService.partialValidationMessage(
                sheetFieldService.resolveForSheet(sheet), dto.getSheetFormData());
        return message == null
                ? null
                : new LogSheetSubmitResult(dto.getLocalId(), sheet.getId(), message, "VALIDATION_ERROR");
    }

    /**
     * The same answers on a round still being walked: everything answered so far, and nothing
     * about what is still missing.
     *
     * <p>A progress push reports a partial round by definition — the operator is at asset seven
     * of forty — so there is nothing here that could even look like a completeness check. What
     * it does check is the shape of the answers that <em>are</em> there, so the supervisor's
     * live view never shows a value the column could not hold.
     */
    private LogSheetProgressResult validateProgressSheetForm(LogSheetProgressItem item,
                                                             LogSheet sheet, Long serverId) {
        if (item.getSheetFormData() == null) {
            return null;
        }
        String message = sheetFieldService.partialValidationMessage(
                sheetFieldService.resolveForSheet(sheet), item.getSheetFormData());
        return message == null
                ? null
                : progressResult(item, serverId, message, "VALIDATION_ERROR", null);
    }

    /**
     * @param submitted       {@code null} means this request did not carry the round-level form
     * @param enforceRequired true only on the round-level form's own save button
     */
    private void validateWebSheetFormData(LogSheet sheet, Map<String, Object> submitted,
                                          boolean enforceRequired) {
        if (submitted == null) {
            return;
        }
        List<FieldDefinition> questions = sheetFieldService.resolveForSheet(sheet);
        String message = enforceRequired
                ? sheetFieldService.validationMessage(questions, submitted)
                : sheetFieldService.partialValidationMessage(questions, submitted);
        if (message != null) {
            throw new IllegalArgumentException(message);
        }
    }

    /**
     * Pairs a round-level coordinate's two raw web inputs into one stored value.
     *
     * <p>The per-asset twin resolves definitions by class and walks the entries; a round-level
     * form belongs to no class and is one map, so this hands the same helper the sheet's own
     * questions and a null class id. Returns the input untouched — and reads nothing — for the
     * overwhelming majority of rounds, which ask no coordinate.
     */
    private Map<String, Object> normaliseWebSheetFormValues(LogSheet sheet,
                                                            Map<String, Object> sheetValues) {
        if (sheetValues == null || sheetValues.isEmpty()) {
            return sheetValues;
        }
        List<FieldDefinition> questions = sheetFieldService.resolveForSheet(sheet);
        if (questions.stream().noneMatch(d -> LocationValues.isLocationField(d.getDataType()))) {
            return sheetValues;
        }
        return normaliseLocationValues(sheetValues, questions, null);
    }

    /**
     * Applies the round's own answers, keeping whatever they replaced.
     *
     * <h2>Three rules, each of which has cost this codebase a defect elsewhere</h2>
     *
     * <p><b>Null is "not submitted", not "cleared".</b> The per-asset dialog saves one asset
     * and must leave the round-level answers exactly where they were; so must a save that
     * only carries notes.
     *
     * <p><b>No answers is one value, not two.</b> An empty map and null both mean "nobody has
     * answered", so the column is normalised to null. Without that, submitting an untouched
     * empty form would compare unequal to the stored null, write a revision of nothing and
     * move authorship to whoever pressed save.
     *
     * <p><b>Authorship moves only when the answers do</b> (AGENTS.md #20), and the history row
     * hangs off that same decision — answers whose author changed with no history row, and a
     * history row for a save that changed nothing, are each a lie of their own kind.
     *
     * @return true when the sheet was modified and needs saving
     */
    private boolean applyWebSheetFormValues(LogSheet sheet, Map<String, Object> submitted) {
        return applySheetFormValues(sheet, submitted, SecurityUtils.currentUserId(),
                ActionSource.WEB, DRAFT_SOURCE_WEB, System.currentTimeMillis());
    }

    /**
     * The same, from a tablet.
     *
     * <p>Split from the web entry point rather than copied: both surfaces write one column pair
     * under one set of rules, and a second copy would be the place one of them quietly stopped
     * recording history. The only differences are who is acting and which surface is stamped.
     */
    private boolean applyMobileSheetFormValues(LogSheet sheet, Map<String, Object> submitted,
                                               Long actorUserId, long now) {
        return applySheetFormValues(sheet, submitted, actorUserId,
                ActionSource.MOBILE, DRAFT_SOURCE_MOBILE, now);
    }

    private boolean applySheetFormValues(LogSheet sheet, Map<String, Object> submitted,
                                         Long actorUserId, ActionSource source,
                                         String sourceName, long now) {
        if (submitted == null) {
            return false;
        }
        List<FieldDefinition> questions = sheetFieldService.resolveForSheet(sheet);
        if (questions.isEmpty()) {
            // This round has no form of its own. `retainKnownKeys` would answer the same
            // thing — an empty schema allows no keys — but returning here also keeps a sheet
            // that never had questions from being marked edited by a request that invented them.
            return false;
        }
        Map<String, Object> stored = emptyToNull(sheet.getSheetFormData());
        // A round-level signature covers the round's own answers, and is stamped here on both
        // surfaces, before the comparison — see SignatureValues.
        // A ROUND-scope signature also covers every asset's readings; they are gathered only if
        // such a signature is actually being stamped. Every caller applies a request's entries
        // before this, so they are the readings that arrived with it.
        Map<String, Object> stamped = lookupAnswerService.stamp(
                com.hnp.backendofflinefirst.domain.CalculatedValues.stamp(
                        sheetFieldService.storable(questions, submitted), questions),
                stored, questions);
        stamped = assetAnswerService.stamp(stamped, stored, questions);
        Map<String, Object> next = emptyToNull(SignatureValues.stamp(
                stamped, stored, questions, actorUserId, now,
                () -> signatureVerificationService.roundAnswers(sheet)));
        if (Objects.equals(stored, next)) {
            return false;
        }
        // Before the mutation, while the sheet still holds what is about to be lost.
        sheetRevisionService.recordSupersededAnswers(sheet, actorUserId, source, now);
        freezeOwnQuestionsIfCustom(sheet, questions);
        sheet.setSheetFormData(next);
        sheet.setSheetFormFilledByUserId(actorUserId);
        sheet.setSheetFormUpdatedAt(now);
        sheet.setSheetFormSource(sourceName);
        return true;
    }

    /**
     * A <b>custom</b> sheet freezes its own questions the first time one is answered.
     *
     * <p>A template-raised round freezes at generation and never reaches this: it already has a
     * snapshot, and re-writing one would be the bug the snapshot exists to prevent. A custom
     * sheet cannot freeze that early, because it is created before its questions are written
     * onto it — so it resolves them live, stays editable while nobody has answered, and becomes
     * fixed at the moment the first answer makes the wording matter.
     *
     * <p>Frozen from {@code resolved} — the very list this submission was validated against —
     * rather than re-read from the table. Re-reading would open a window in which the accepted
     * keys and the stored description came from two different reads of an editable list.
     */
    private void freezeOwnQuestionsIfCustom(LogSheet sheet, List<FieldDefinition> resolved) {
        if (sheet.getTemplateId() != null || sheet.getSheetFieldDefinitionsSnapshot() != null) {
            return;
        }
        List<FieldDefinitionSnapshot> frozen = sheetFieldService.freeze(resolved);
        if (!frozen.isEmpty()) {
            sheet.setSheetFieldDefinitionsSnapshot(frozen);
            if (instructionBlocks != null) {
                instructionBlocks.freezeQuestionsOnto(sheet, frozen);
            }
        }
    }

    /**
     * How the device says this reading was captured.
     *
     * <p><b>Two fields, in order, because the contract grew one.</b> {@code entrySource} is the
     * V11 field and names the channel outright — it exists because {@code manualEntry}, a
     * boolean, cannot distinguish a QR scan from a tag scan, and a report that merged them would
     * overstate what half its rows prove. {@code manualEntry} is still read when the newer field
     * is absent, so a tablet that has not been updated keeps labelling its readings exactly as
     * it always did.
     *
     * <p><b>An unrecognised value falls back rather than failing.</b> This is a label, not a
     * credential — the server never witnessed the scan and has never claimed to — so a client
     * sending a channel this build has not heard of should not have its operator's readings
     * refused. It is recorded as the boolean would have recorded it, which is the most this
     * server can honestly say about it.
     *
     * <p>{@code WEB} is refused the same way: it is this server's own word for a reading typed
     * into the admin panel, and a tablet claiming it would make the detail page say a round was
     * filled on a screen nobody opened.
     */
    private static LogSheetEntrySource reportedEntrySource(LogSheetEntryDto dto) {
        LogSheetEntrySource fallback = Boolean.TRUE.equals(dto.getManualEntry())
                ? LogSheetEntrySource.PWA_MANUAL
                : LogSheetEntrySource.PWA_NFC;
        String reported = dto.getEntrySource();
        if (reported == null || reported.isBlank()) {
            return fallback;
        }
        try {
            LogSheetEntrySource parsed = LogSheetEntrySource.valueOf(reported.trim().toUpperCase());
            return parsed == LogSheetEntrySource.WEB ? fallback : parsed;
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** One representation for "nobody has answered", so a no-op save compares equal. */
    private static Map<String, Object> emptyToNull(Map<String, Object> values) {
        return values == null || values.isEmpty() ? null : values;
    }

    /**
     * @param notes {@code null} leaves existing notes unchanged; blank clears; otherwise trimmed text (max 4000).
     * @return true when the entity was modified
     */
    private boolean applyWebNotes(LogSheet sheet, String notes) {
        if (notes == null) {
            return false;
        }
        String trimmed = notes.trim();
        if (trimmed.length() > 4000) {
            throw new IllegalArgumentException("Log sheet notes must be at most 4000 characters.");
        }
        String normalized = trimmed.isEmpty() ? null : trimmed;
        if (Objects.equals(sheet.getNotes(), normalized)) {
            return false;
        }
        sheet.setNotes(normalized);
        return true;
    }

    /**
     * Normalises a whole web submission before anything reads it.
     *
     * <p>Runs at the entry points rather than inside {@code applyWebEntryValues} so that
     * validation and storage see the same values. The web form posts a location as two raw
     * strings; until they are paired they are neither a coordinate nor an empty field, and
     * validating them in that state rejected every location field on the sheet.
     */
    private Map<String, Map<String, Object>> normaliseWebEntryValues(
            LogSheet sheet, Map<String, Map<String, Object>> entryValues) {
        if (entryValues == null || entryValues.isEmpty()) {
            return entryValues;
        }
        List<LogSheetEntry> entries = entriesNamedIn(sheet, entryValues);
        List<FieldDefinition> fieldDefs = resolveFieldDefinitions(sheet, entries);
        if (sheet.getEntrySchema() == null && fieldDefs.stream().noneMatch(d -> LocationValues.isLocationField(d.getDataType()))) {
            // Nothing to do for the overwhelming majority of sheets.
            return entryValues;
        }
        Map<String, Map<String, Object>> out = new LinkedHashMap<>(entryValues);
        for (LogSheetEntry entry : entries) {
            Map<String, Object> values = out.get(String.valueOf(entry.getId()));
            if (values == null) {
                continue;
            }
            String unknown = unknownIssuedKey(sheet, entry.getAssetId(), values);
            if (unknown != null) throw new IllegalArgumentException(unknown);
            out.put(String.valueOf(entry.getId()),
                    normaliseLocationValues(values, LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, fieldDefs), entry.getClassId()));
        }
        return out;
    }

    /**
     * Turns the web form's two same-named coordinate inputs into the stored location object.
     *
     * <p>The mobile app already sends the canonical shape, so only the web path needs this —
     * but both must end up identical in the database, or every reader (display, Excel export,
     * a future map) would have to cope with two shapes and would eventually get one wrong.
     *
     * <p>A pair that will not parse is dropped rather than stored: validation then reports the
     * field as unanswered, which is true, instead of storing half a position that looks real.
     */
    private Map<String, Object> normaliseLocationValues(Map<String, Object> values,
                                                        List<FieldDefinition> fieldDefs,
                                                        Long classId) {
        if (values == null || values.isEmpty()) {
            return values;
        }
        Map<String, Object> out = new LinkedHashMap<>(values);
        for (FieldDefinition def : fieldDefs) {
            if (def.getKey() == null || !LocationValues.isLocationField(def.getDataType())) {
                continue;
            }
            if (classId != null && def.getClassId() != null && !classId.equals(def.getClassId())) {
                continue;
            }
            if (!out.containsKey(def.getKey())) {
                continue;
            }
            Object stored = LocationValues.fromWebPair(out.get(def.getKey()));
            if (stored == null) {
                out.remove(def.getKey());
            } else {
                out.put(def.getKey(), stored);
            }
        }
        return out;
    }

    /**
     * Refuses posted readings whose answers are malformed — {@code validatePartialEntry}, the
     * same rule a tablet's progress push is held to. Throws the same sentence the completion
     * path does, so {@code ErrorTranslator} words it once for both.
     */
    private void assertWebEntryValuesWellFormed(LogSheet sheet, List<LogSheetEntry> entries,
                                                List<FieldDefinition> fieldDefs,
                                                Map<String, Map<String, Object>> entryValues) {
        if (sheet.getEntrySchema() == null && fieldDefs.isEmpty()) {
            return;
        }
        List<String> errors = new ArrayList<>();
        Map<Long, String> assetCodes = null;
        for (LogSheetEntry entry : entries) {
            Map<String, Object> values = entryValues.get(String.valueOf(entry.getId()));
            if (values == null) {
                continue;
            }
            List<ValidationIssue> issues = FormDataValidationSupport.validatePartialEntry(
                    values, LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, fieldDefs));
            if (issues.isEmpty()) {
                continue;
            }
            if (assetCodes == null) {
                // Only on a refusal: the asset's code is for the message, and a valid save
                // must not pay a lookup to word an error it does not have.
                assetCodes = assetCodesById(entries);
            }
            errors.add(FormDataValidationSupport.formatIssues(
                    entry.getAssetId(), entry.getAssetName(), assetCodes.get(entry.getAssetId()), issues));
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join(" | ", errors));
        }
    }

    private void applyWebEntryValues(LogSheet sheet, Map<String, Map<String, Object>> entryValues) {
        if (entryValues == null || entryValues.isEmpty()) return;
        long now = System.currentTimeMillis();
        List<LogSheetEntry> entries = entriesNamedIn(sheet, entryValues);
        List<FieldDefinition> fieldDefs = resolveFieldDefinitions(sheet, entries);
        // The shape of what is being written, before any of it is: a number that is not one, an
        // option outside the list, a value outside its entry limit (roadmap §40). Never what is
        // missing — this is also every draft, and a draft is incomplete by definition.
        //
        // The completion path validated the whole sheet already, so this is a no-op there. It is
        // the per-asset dialog it exists for: that save used to store anything it was sent and
        // leave the refusal to «تأیید نهایی», on another screen, after the operator had been told
        // the value was saved — the mirror of what a tablet's progress push already refuses.
        // Here, from the entries and definitions this method loads anyway, so it costs no query.
        assertWebEntryValuesWellFormed(sheet, entries, fieldDefs, entryValues);
        for (LogSheetEntry entry : entries) {
            Map<String, Object> values = entryValues.get(String.valueOf(entry.getId()));
            if (values == null) continue;
            List<FieldDefinition> entryDefs = LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, fieldDefs);
            Map<String, Object> previousFormData = entry.getFormData();
            // Same as the mobile path: stamp before comparing (roadmap §32).
            values = SignatureValues.stamp(
                    lookupAnswerService.stamp(storableFormData(values, entryDefs), previousFormData, entryDefs),
                    previousFormData, entryDefs, SecurityUtils.currentUserId(), now);
            boolean hadData = hasEntryFormData(previousFormData);
            // Only reattribute authorship when the value actually changed (AGENTS.md gotcha #20).
            // The web fill page used to make this essential by resubmitting every entry on every
            // save, touched or not; it now posts one asset at a time, so the case is rarer —
            // confirming a dialog without editing anything. The guard stays because the mobile
            // path still resends the whole device state, and because "saved without changing"
            // must not reassign somebody else's reading either way.
            boolean formDataChanged = !Objects.equals(previousFormData, values);
            // Same rule as the mobile path: keep what this save replaces, and only when it
            // really replaces something. This is the case the table was built for — a supervisor
            // reopening a delivered round and correcting an operator's reading in the browser.
            if (formDataChanged) {
                revisionService.recordSupersededValue(
                        entry, sheet, SecurityUtils.currentUserId(), ActionSource.WEB, now);
            }
            entry.setFormData(values);
            EntrySeverityEvaluator.apply(entry, entryDefs);
            if (rateOfChangeApplier != null) {
                long before = sheet.getCompletedAt() != null ? sheet.getCompletedAt() : now;
                rateOfChangeApplier.apply(entry, entryDefs, before);
            }
            if (!hasEntryFormData(values)) {
                logSheetEntryRepository.save(entry);
                continue;
            }
            if (!hadData && entry.getCreatedAt() == null) {
                entry.setCreatedAt(now);
            } else {
                if (entry.getCreatedAt() == null) {
                    entry.setCreatedAt(now);
                }
                entry.setUpdatedAt(now);
            }
            if (formDataChanged) {
                entry.setEntrySource(LogSheetEntrySource.WEB);
                entry.setFilledByUserId(SecurityUtils.currentUserId());
            }
            logSheetEntryRepository.save(entry);
        }
    }

    /**
     * The entries of this sheet that a web save names, and no others (roadmap §8c).
     *
     * <p>Both web writers skip every entry the request does not name, so reading the whole sheet
     * only to skip it made the per-asset dialog cost O(n) rows per save and O(n²) to fill a round.
     * Reading the named ids, scoped to the sheet, gives the same result: an id that is not on this
     * sheet, or not a number, was skipped before and is not returned now. A completion names every
     * entry, so it still reads them all.
     */
    private List<LogSheetEntry> entriesNamedIn(LogSheet sheet, Map<String, Map<String, Object>> entryValues) {
        Set<Long> ids = new java.util.LinkedHashSet<>();
        for (String key : entryValues.keySet()) {
            try {
                ids.add(Long.valueOf(key));
            } catch (NumberFormatException ignored) {
                // Not an entry id: nothing was ever written under it.
            }
        }
        if (ids.isEmpty()) return List.of();
        return logSheetEntryRepository.findByLogSheetIdAndIdInOrderByIdAsc(sheet.getId(), ids);
    }

    private List<FieldDefinition> resolveFieldDefinitions(LogSheet sheet, List<LogSheetEntry> entries) {
        if (sheet.getFieldDefinitionsSnapshot() != null) {
            return fieldDefinitionsService.resolveForEntries(sheet, List.of());
        }
        return fieldDefinitionsService.resolveForEntries(sheet, entries);
    }

    private Map<Long, String> assetCodesById(List<LogSheetEntry> entries) {
        Set<Long> assetIds = entries.stream()
                .map(LogSheetEntry::getAssetId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (assetIds.isEmpty()) {
            return Map.of();
        }
        return assetEntryRepository.findAllById(assetIds).stream()
                .filter(asset -> asset.getAssetCode() != null && !asset.getAssetCode().isBlank())
                .collect(Collectors.toMap(AssetEntry::getId, AssetEntry::getAssetCode, (left, right) -> left));
    }

    /**
     * What may actually be written to {@code log_sheet_entries.form_data}.
     *
     * <p>Two filters, and the second one is newer than this project's first live bug in this
     * area. {@code retainKnownKeys} drops keys the sheet's frozen schema does not define and
     * canonicalises attachment and location values. {@code answeredOnly} then drops the keys
     * that carry no answer, so an asset nobody filled stores {@code {}}.
     *
     * <p>Both callers need the second filter and for the same reason: <b>each of them submits
     * every entry of the sheet, not just the ones that changed.</b> The web fill form posts all
     * of them on every save, and a mobile submit resends everything on the device. Without this,
     * one save writes {@code {"Bar": "", "Status": ""}} onto every asset in the sheet — which is
     * precisely the damage V4 exists to repair, and which then defeated the PWA's merge.
     *
     * <p><b>{@code entryDefs} must be this asset's resolved schema</b> — {@code defsForEntry},
     * not {@code defsForClass}. {@code retainKnownKeys} keeps only what the definitions name, so
     * a field a {@code FULL} asset adds is not merely judged against the wrong band if the class
     * list is passed here: the operator's value is dropped on the way to the database, silently.
     */
    private static Map<String, Object> storableFormData(Map<String, Object> formData,
                                                        List<FieldDefinition> entryDefs) {
        // Calculated fields last: the server's value replaces whatever the client sent, computed
        // from the operands that survived the two filters (roadmap §64 D3–D4).
        return com.hnp.backendofflinefirst.domain.CalculatedValues.stamp(
                FormDataValidationSupport.answeredOnly(
                        FormDataValidationSupport.retainKnownKeys(
                                formData, entryDefs == null ? List.of() : entryDefs)),
                entryDefs);
    }

    private List<Map<String, Object>> entriesToPayload(List<LogSheetEntryDto> entries) {
        List<Map<String, Object>> payload = new ArrayList<>();
        if (entries == null) return payload;
        for (LogSheetEntryDto e : entries) {
            Map<String, Object> m = new HashMap<>();
            m.put("assetId", e.getAssetId());
            m.put("assetName", e.getAssetName());
            if (e.getEntrySource() != null) m.put("entrySource", e.getEntrySource());
            if (e.getManualEntry() != null) m.put("manualEntry", e.getManualEntry());
            m.put("formData", e.getFormData());
            m.put("createdAt", e.getCreatedAt());
            m.put("updatedAt", e.getUpdatedAt());
            payload.add(m);
        }
        return payload;
    }

    /**
     * Whether this incoming entry would destroy a stored answer that its device never saw.
     *
     * <h2>The failure it prevents</h2>
     *
     * <p>A mobile submit resends <b>every</b> entry on the device, including assets the operator
     * never opened. So the payload for a reopened sheet carries blanks for everything somebody
     * else filled in the meantime, and {@code setFormData} used to write them: operator fills
     * three assets and syncs, supervisor reopens the sheet and fills two more in the browser,
     * supervisor reassigns it back, the operator's next submit blanks the supervisor's two. Seen
     * on log sheet 85, where the wiped rows still carry {@code entry_source = WEB} and a
     * {@code filled_by_user_id} — attribution left standing over values that are gone.
     *
     * <h2>How "never saw it" is decided</h2>
     *
     * <p>{@code created_at} and {@code updated_at} are only ever written when the answers change,
     * so together they are the entry's version. The device echoes back whatever the last bundle
     * gave it for an entry it did not touch. Therefore:
     *
     * <ul>
     *   <li><b>pair matches</b> — the device is up to date with this entry. It may blank it; that
     *       is an operator deliberately clearing a reading, and clearing has to keep working.</li>
     *   <li><b>pair differs</b> — the stored answer arrived after the device's last sync, so the
     *       blank is stale echo rather than intent. Refuse it.</li>
     * </ul>
     *
     * <p>Equality, not ordering: for an untouched entry the device is echoing the server's own
     * numbers, so no comparison of two clocks is involved and device clock skew cannot flip the
     * decision.
     *
     * <h2>What this deliberately does not cover</h2>
     *
     * <p>Only the destructive direction. When both sides hold answers the merge stays
     * last-writer-wins at <b>entry</b> level — a decision taken knowingly: field-level merging
     * would resolve that case too, and is a much larger change for a much rarer conflict.
     */
    private static boolean wouldBlankUnseenAnswer(LogSheetEntryDto dto,
                                                  LogSheetEntry entry,
                                                  Map<String, Object> incomingFormData,
                                                  boolean storedHasAnswers) {
        if (!storedHasAnswers || hasEntryFormData(incomingFormData)) {
            return false;
        }
        return !Objects.equals(dto.getCreatedAt(), entry.getCreatedAt())
                || !Objects.equals(dto.getUpdatedAt(), entry.getUpdatedAt());
    }

    /**
     * Whether an entry holds any answer.
     *
     * <p>Delegates rather than reimplementing: this was a second copy of the rule, and a second
     * copy is how the rule drifts. {@link FormDataValidationSupport#isAnswered} is the only
     * definition, and it is the one the storage paths and the PWA now agree on.
     */
    private static boolean hasEntryFormData(Map<String, Object> formData) {
        return FormDataValidationSupport.hasMeaningfulFormData(formData);
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T v : values) {
            if (v != null) return v;
        }
        return null;
    }
}
