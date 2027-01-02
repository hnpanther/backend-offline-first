package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.OutboundRequestState;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.OutboundActionRepository;
import com.hnp.backendofflinefirst.repository.OutboundRequestRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Question;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.QuestionKind;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Pressing a button on a record (V71, V89): the request is built, stored and put on the record's
 * history in one transaction, and sent after the commit by {@link OutboundDelivery}. One engine for
 * every kind of record; what differs is the record's {@link ActionSubject}.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>Everything is checked again at the press: the button is active, shown on this channel and
 *       given to one of the person's roles; its target exists and is active; the record is visible to
 *       the person and in a state that may send; and the button's conditions still hold. A page open
 *       for an hour cannot send for a record voided meanwhile.</li>
 *   <li>The body is built now and stored. A retry sends the same bytes; the record edited later does
 *       not change a request already made — a new press does, and names the request before it.</li>
 *   <li>An exclusive button («فقط یک درخواست باز») refuses a second press while one is queued,
 *       sent or accepted — the partial unique index is the last word, so two people pressing at
 *       once get one request and one clear message.</li>
 *   <li>Nothing a request does, and nothing that comes back, changes the record.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OutboundRequestService {

    public static final int MAX_NOTE = 500;
    public static final int SHOWN_REQUESTS = 50;
    /** Presses a tablet may ask about at once; one record never has more buttons waiting. */
    static final int MAX_NAMED = 50;

    private final OutboundRequestRepository requestRepository;
    private final OutboundActionRepository actionRepository;
    private final OutboundTargetRepository targetRepository;
    private final UserRepository userRepository;
    private final ActionSubjects subjects;
    private final OutboundFacts facts;
    private final OutboundBodies bodies;
    private final DateUtils dateUtils;
    private final OutboundDelivery delivery;

    /**
     * A button a page shows, with its questions ready for the form.
     *
     * @param sentLabels the record's own answers that will leave, by label, said before the press
     */
    public record Available(OutboundAction action, String targetName, List<Question> questions,
                            OutboundRequest openRequest, List<String> sentLabels) {}

    /**
     * What a page or a tablet shows about one record: its buttons, its newest {@value #SHOWN_REQUESTS}
     * requests with any older one that is still open or was asked for by id (R-83), and which of them
     * were made before the record's content last changed.
     *
     * @param older      how many more requests the record has; «درخواست‌ها به سامانه‌های دیگر» lists them all
     * @param resendable the failed or refused ones this person may send again from here
     */
    public record RecordView(ActionRecord record, List<Available> buttons, List<OutboundRequest> requests, Set<UUID> outdated,
                             Set<UUID> resendable, long older) {}

    /** Who presses, and from where. */
    public record Presser(Long userId, ActionSource source, UUID requestId) {
        public static Presser panel(Long userId) {
            return new Presser(userId, ActionSource.WEB, null);
        }

        /** A tablet names its press, so one repeated after a lost answer finds the request it already made. */
        public static Presser tablet(Long userId, UUID requestId) {
            return new Presser(userId, ActionSource.MOBILE, requestId);
        }

        boolean onTablet() {
            return source == ActionSource.MOBILE;
        }
    }

    /**
     * The buttons this record offers this person now, and its requests. A closed record offers none.
     *
     * @param mayPress false leaves the buttons out for somebody without the permission to press one
     */
    @Transactional(readOnly = true)
    public RecordView view(OutboundSubjectType type, Long recordId, Long userId, boolean tablet, boolean mayPress) {
        return view(type, recordId, userId, tablet, mayPress, List.of());
    }

    /** @param named requests of this record to include whatever their age: a tablet's unanswered presses */
    @Transactional(readOnly = true)
    public RecordView view(OutboundSubjectType type, Long recordId, Long userId, boolean tablet, boolean mayPress,
                           Collection<UUID> named) {
        ActionSubject subject = subjects.of(type);
        ActionRecord record = subject.view(recordId);
        List<OutboundRequest> requests = new ArrayList<>(requestRepository.findRecent(type, recordId, PageRequest.of(0, SHOWN_REQUESTS)));
        long total = requests.size();
        if (total == SHOWN_REQUESTS) {
            total = requestRepository.countBySubjectAndRecordId(type, recordId);
            Set<UUID> shown = requests.stream().map(OutboundRequest::getId).collect(Collectors.toSet());
            requestRepository.findOpenOrNamed(type, recordId, named.stream().limit(MAX_NAMED).toList()).stream()
                    .filter(r -> !shown.contains(r.getId())).forEach(requests::add);
        }
        List<Available> buttons = new ArrayList<>();
        if (mayPress && record.open()) {
            List<OutboundAction> offered = actionRepository.findOffered(type.name(), record.formId(), tablet, userId);
            Map<Long, String> targets = new HashMap<>();
            if (!offered.isEmpty()) {
                targetRepository.findAll().forEach(t -> targets.put(t.getId(), t.getName()));
            }
            for (OutboundAction action : offered) {
                if (subject.matches(record, Filters.parse(action.getFilters()))) {
                    buttons.add(new Available(action, targets.get(action.getTargetId()),
                            OutboundActionDefinition.parseQuestions(action.getQuestions()),
                            action.isOneOpen() ? openOf(requests, action.getId()) : null, sentLabels(action, record.fields())));
                }
            }
        }
        Set<Long> pressable = buttons.stream().map(b -> b.action().getId()).collect(Collectors.toSet());
        Set<UUID> resendable = requests.stream()
                .filter(r -> r.getState().isResendable() && r.getActionId() != null && pressable.contains(r.getActionId()))
                .map(OutboundRequest::getId).collect(Collectors.toSet());
        return new RecordView(record, buttons, requests, outdated(subject, record, requests), resendable, total - requests.size());
    }

    private static Set<UUID> outdated(ActionSubject subject, ActionRecord record, List<OutboundRequest> requests) {
        String digest = requests.isEmpty() ? null : subject.contentDigest(record);
        Long changedAt = record.changedAt();
        return requests.stream()
                .filter(r -> digest != null && r.getContentDigest() != null ? !digest.equals(r.getContentDigest())
                        : changedAt != null && r.getRequestedAt() < changedAt)
                .map(OutboundRequest::getId).collect(Collectors.toSet());
    }

    private static OutboundRequest openOf(List<OutboundRequest> requests, Long actionId) {
        return requests.stream().filter(r -> actionId.equals(r.getActionId()) && r.getState().isOpen()).findFirst().orElse(null);
    }

    /** Every answer of the record a press would send, ticked for the envelope or named by a mapped row. */
    static List<String> sentLabels(OutboundAction action, RecordFields fields) {
        Set<String> keys = new LinkedHashSet<>();
        BodyMapping mapping = action.getBodyMapping() == null ? null : BodyMapping.parse(action.getBodyMapping());
        if (action.getBodyShape().hasEnvelope() || (mapping != null && mapping.standardAt() != null)) {
            keys.addAll(OutboundActionDefinition.parseSentFields(action.getSentFields()));
        }
        if (mapping != null) {
            mapping.rows().stream().map(OutboundActionDefinition.BodyRow::field).filter(OutboundCatalogue::isField)
                    .map(OutboundCatalogue::fieldKey).forEach(keys::add);
        }
        return keys.stream().map(fields::definition).filter(Objects::nonNull)
                .map(def -> def.getLabel() == null || def.getLabel().isBlank() ? def.getKey() : def.getLabel()).toList();
    }

    /** The newest request of each asset of a round, by entry id. */
    @Transactional(readOnly = true)
    public Map<Long, OutboundRequest> latestOfRoundAssets(Long logSheetId) {
        Map<Long, OutboundRequest> latest = new HashMap<>();
        requestRepository.findLatestOfRoundAssets(logSheetId).forEach(r -> latest.put(r.getLogSheetEntryId(), r));
        return latest;
    }

    /** Whether any working button stands on this kind of record for this person — so a page need not offer an empty one. */
    @Transactional(readOnly = true)
    public boolean anyOffered(OutboundSubjectType type, Long formId, boolean tablet, Long userId) {
        return !actionRepository.findOffered(type.name(), formId, tablet, userId).isEmpty();
    }

    /**
     * Presses a button.
     *
     * @param rawAnswers question key → what the form posted
     * @throws IllegalArgumentException / IllegalStateException with a Persian message for the page
     */
    @Transactional
    public OutboundRequest press(OutboundSubjectType type, Long recordId, Long actionId, Map<String, String> rawAnswers,
                                 Presser by) {
        ActionSubject subject = subjects.of(type);
        ActionRecord record = subject.lock(recordId);
        if (by.requestId() != null) {
            OutboundRequest made = requestRepository.findById(by.requestId()).orElse(null);
            if (made != null) {
                // The tablet did not hear the answer and asked again: one press, one request.
                if (made.getSubject() == type && recordId.equals(made.getRecordId()) && actionId.equals(made.getActionId())
                        && by.userId().equals(made.getRequestedByUserId())) {
                    return made;
                }
                throw new IllegalArgumentException("شناسهٔ این درخواست قبلاً استفاده شده است؛ دوباره تلاش کنید.");
            }
        }
        OutboundAction action = requirePressable(actionId, record, by);
        OutboundTarget target = targetRepository.findById(action.getTargetId())
                .orElseThrow(() -> new IllegalStateException("سامانهٔ مقصد این دکمه حذف شده است."));
        if (!record.open()) {
            throw new IllegalStateException(record.closedReason());
        }
        if (!subject.matches(record, Filters.parse(action.getFilters()))) {
            throw new IllegalStateException("این دکمه برای این مورد در دسترس نیست.");
        }
        if (action.isOneOpen()) {
            requestRepository.findOpen(action.getId(), recordId).ifPresent(open -> {
                throw new IllegalStateException("درخواست باز دیگری با شمارهٔ " + shortId(open.getId())
                        + " برای همین مورد وجود دارد (" + open.getState().labelFa() + ").");
            });
        }
        List<Question> questions = OutboundActionDefinition.parseQuestions(action.getQuestions());
        Map<String, Object> answers = validateAnswers(questions, rawAnswers);
        User requester = userRepository.findById(by.userId())
                .orElseThrow(() -> new IllegalStateException("کاربر پیدا نشد."));

        UUID requestId = by.requestId() != null ? by.requestId() : UUID.randomUUID();
        UUID previousId = requestRepository.findFirstByActionIdAndRecordIdOrderByRequestedAtDesc(action.getId(), recordId)
                .map(OutboundRequest::getId).orElse(null);
        long now = System.currentTimeMillis();
        OutboundFacts.Facts f = facts.gather(subject, record, action, requestId, previousId, now, requester, answers);
        OutboundBodies.Built built = bodies.build(f, action.getBodyShape(), action.getBodyMapping());
        if (!built.missingRequired().isEmpty()) {
            throw new IllegalStateException("این اطلاعات لازم سامانهٔ مقصد خالی است: "
                    + String.join("، ", built.missingRequired()) + ". اول آن را کامل کنید.");
        }
        String note = built.note();

        OutboundRequest request = new OutboundRequest();
        request.setId(requestId);
        request.setActionId(action.getId());
        request.setActionLabel(action.getLabel());
        request.setTargetId(target.getId());
        request.setTargetName(target.getName());
        request.setDestination(OutboundTargetService.origin(target.getUrl()));
        request.setSubject(type);
        request.setRecordId(recordId);
        subject.stamp(request, record);
        request.setPreviousRequestId(previousId);
        request.setSource(by.source());
        request.setState(OutboundRequestState.QUEUED);
        request.setExclusive(action.isOneOpen());
        request.setAnswers(OutboundActionDefinition.JSON.valueToTree(answers).toString());
        request.setBody(built.body().toString());
        request.setBodyShape(action.getBodyShape());
        request.setMappingVersion(action.getMappingVersion());
        request.setAnswerMapping(action.getAnswerMapping());
        request.setAnswerMaxBytes(action.getAnswerMaxBytes());
        request.setContentDigest(subject.contentDigest(record));
        request.setRequestedByUserId(by.userId());
        request.setRequestedAt(now);
        request.setAttempts(0);
        request.setNextAttemptAt(now);
        request.setNote(limit(note, MAX_NOTE));
        request.setUpdatedAt(now);
        try {
            requestRepository.saveAndFlush(request);
        } catch (DataIntegrityViolationException e) {
            // Two presses at once: the partial unique index let one through.
            throw new IllegalStateException("درخواست باز دیگری برای همین مورد همین حالا ثبت شد؛ صفحه را تازه کنید.");
        }
        subject.history(request, OutboundEvent.REQUESTED, historyNote(request) + (note == null ? "" : " — " + note), by.userId());
        log.info("User {} requested '{}' for {} {} -> target {} (request {})", by.userId(), action.getLabel(),
                type, recordId, target.getId(), requestId);
        afterCommit(delivery::nudge);
        return request;
    }

    /** The button, if this person may press it here at all; the reason is said, one question at a time. */
    private OutboundAction requirePressable(Long actionId, ActionRecord record, Presser by) {
        OutboundAction action = actionRepository.findById(actionId)
                .filter(a -> a.getSubject() == record.type())
                .orElseThrow(() -> new IllegalArgumentException("این دکمه دیگر وجود ندارد."));
        if (!action.isActive()) {
            throw new IllegalStateException("این دکمه غیرفعال شده است.");
        }
        targetRepository.findById(action.getTargetId()).filter(t -> !t.isActive()).ifPresent(t -> {
            throw new IllegalStateException("سامانهٔ مقصد «" + t.getName() + "» غیرفعال است.");
        });
        if (!mayUse(action, record, by.onTablet(), by.userId())) {
            throw new IllegalStateException("این دکمه برای نقش شما یا برای این مورد فعال نیست.");
        }
        return action;
    }

    private boolean mayUse(OutboundAction action, ActionRecord record, boolean tablet, Long userId) {
        return actionRepository.findOffered(record.type().name(), record.formId(), tablet, userId).stream()
                .anyMatch(a -> a.getId().equals(action.getId()));
    }

    /** «صدور درخواست کار → CMMS (درخواست 1a2b3c4d)», the way every history names a request. */
    static String historyNote(OutboundRequest request) {
        return request.getActionLabel() + " → " + request.getTargetName() + " (درخواست " + shortId(request.getId()) + ")";
    }

    /**
     * Resends one of a record's own requests, from that record's page: only a request of this record, and
     * only by a person who could press its button on this record now. A button switched off or deleted
     * since asks nobody's role any more, so its requests are the administrator's list's.
     */
    @Transactional
    public OutboundRequest resendFrom(OutboundSubjectType type, Long recordId, UUID requestId, Long actorUserId) {
        OutboundRequest request = requestRepository.findByIdForUpdate(requestId)
                .filter(r -> r.getSubject() == type && recordId.equals(r.getRecordId()))
                .orElseThrow(() -> new IllegalArgumentException("درخواست پیدا نشد."));
        ActionRecord record = subjects.of(type).lock(recordId);
        if (!mayUse(requireActiveButton(request), record, false, actorUserId)) {
            throw new IllegalStateException("این دکمه برای نقش شما یا برای این مورد فعال نیست.");
        }
        return resend(request, record, actorUserId, false);
    }

    private OutboundAction requireActiveButton(OutboundRequest request) {
        return buttonOf(request).filter(OutboundAction::isActive).orElseThrow(() -> new IllegalStateException(
                "دکمهٔ این درخواست غیرفعال یا حذف شده است؛ فقط از فهرست «درخواست‌ها به سامانه‌های دیگر» می‌توان آن را دوباره فرستاد."));
    }

    private Optional<OutboundAction> buttonOf(OutboundRequest request) {
        return request.getActionId() == null ? Optional.empty() : actionRepository.findById(request.getActionId());
    }

    /**
     * Sends a FAILED or REJECTED request again — the same id and the same body, so a target that
     * did receive it the first time can tell it is a repeat. An exclusive button's request is not
     * resent while another of its requests on the record is open.
     *
     * <p>This is the administrator's list: its permission stands in place of the button's roles, and a
     * request whose button was switched off or deleted can be sent from here alone.
     */
    @Transactional
    public OutboundRequest resend(UUID requestId, Long actorUserId) {
        return resend(locked(requestId), actorUserId, false);
    }

    /**
     * Sends a request to the address its system has now, after that system moved to another server. A
     * decision of its own: the record's data leaves for a place it was not meant for at the press.
     */
    @Transactional
    public OutboundRequest readdress(UUID requestId, Long actorUserId) {
        return resend(locked(requestId), actorUserId, true);
    }

    /** One of «resend every failed one»: nobody reads each, so only those whose button still works. */
    @Transactional
    public OutboundRequest resendOrdinary(UUID requestId, Long actorUserId) {
        OutboundRequest request = locked(requestId);
        requireActiveButton(request);
        return resend(request, actorUserId, false);
    }

    /** Locked before the record, the same order as the delivery and a reported status. */
    private OutboundRequest locked(UUID requestId) {
        return requestRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> new IllegalArgumentException("درخواست پیدا نشد."));
    }

    private OutboundRequest resend(OutboundRequest request, Long actorUserId, boolean toNewAddress) {
        return resend(request, subjects.of(request.getSubject()).lock(request.getRecordId()), actorUserId, toNewAddress);
    }

    private OutboundRequest resend(OutboundRequest request, ActionRecord record, Long actorUserId, boolean toNewAddress) {
        if (!request.getState().isResendable()) {
            throw new IllegalStateException("فقط درخواستی که ناموفق یا رد شده است دوباره فرستاده می‌شود.");
        }
        OutboundTarget target = request.getTargetId() == null ? null
                : targetRepository.findByIdForShare(request.getTargetId()).orElse(null);
        if (target == null) {
            throw new IllegalStateException("سامانهٔ مقصد این درخواست حذف شده است و نمی‌توان آن را دوباره فرستاد.");
        }
        String destination = OutboundTargetService.origin(target.getUrl());
        boolean moved = !destination.equals(request.getDestination());
        if (moved && !toNewAddress) {
            throw new IllegalStateException("نشانی سامانهٔ «" + target.getName()
                    + "» بعد از این درخواست به سرور دیگری رفته است؛ مدیر باید در فهرست درخواست‌ها آن را به نشانی جدید بفرستد.");
        }
        // The same rule as a press: a closed record sends nothing. Without it a resend — or the
        // bulk «resend every failed request» of a target — would raise a work order for
        // equipment already dealt with, and write its answer onto a closed record's history.
        if (!record.open()) {
            throw new IllegalStateException(record.closedReason());
        }
        // An approval taken back, or a value corrected, since the press: the button would not be offered now.
        buttonOf(request).filter(a -> !subjects.of(record.type()).matches(record, Filters.parse(a.getFilters()))).ifPresent(a -> {
            throw new IllegalStateException("این مورد دیگر شرایط دکمهٔ «" + a.getLabel() + "» را ندارد؛ درخواست دوباره فرستاده نمی‌شود.");
        });
        if (request.isExclusive() && request.getActionId() != null) {
            requestRepository.findOpen(request.getActionId(), request.getRecordId())
                    .filter(open -> !open.getId().equals(request.getId()))
                    .ifPresent(open -> {
                        throw new IllegalStateException("درخواست باز دیگری با شمارهٔ " + shortId(open.getId())
                                + " برای همین مورد وجود دارد.");
                    });
        }
        long now = System.currentTimeMillis();
        String earlierLink = request.getExternalUrl();
        request.setState(OutboundRequestState.QUEUED);
        request.setDestination(destination);
        request.setTargetName(target.getName());
        request.setAttempts(0);
        request.setNextAttemptAt(now);
        request.setLastError(null);
        // What the receiver said about the earlier attempt is that attempt's: its number and message are in the
        // record's history already, its link goes there now. Left here, «رد شد: …» stood beside an accepted one.
        request.setLastStatusCode(null);
        request.setExternalId(null);
        request.setExternalUrl(null);
        request.setExternalMessage(null);
        request.setUpdatedAt(now);
        try {
            requestRepository.saveAndFlush(request);
        } catch (DataIntegrityViolationException e) {
            throw new IllegalStateException("درخواست باز دیگری برای همین مورد همین حالا ثبت شد؛ صفحه را تازه کنید.");
        }
        subjects.of(record.type()).history(request, OutboundEvent.RESENT,
                historyNote(request) + (moved ? " — به نشانی جدید " + destination : "")
                        + (earlierLink == null ? "" : " — پیوند پاسخ قبلی: " + earlierLink), actorUserId);
        log.info("User {} resent outbound request {} to {}{}", actorUserId, request.getId(), destination, moved ? " (moved)" : "");
        afterCommit(delivery::nudge);
        return request;
    }

    /** The most «ارسال دوبارهٔ همهٔ ناموفق‌ها» resends in one press. */
    public static final int MAX_BULK_RESEND = 500;

    /**
     * Resends every FAILED request (of one target, or all) the actor may see, oldest first. A
     * REJECTED one is left: the target refused it, and a person should read why before it goes again.
     * So is one whose button is off or gone, whose record no longer qualifies, or whose system moved.
     *
     * @return how many were queued again
     */
    public int resendFailed(Long targetId, Long actorUserId) {
        List<UUID> ids = requestRepository.findFailedIds(targetId, PageRequest.of(0, MAX_BULK_RESEND));
        int queued = 0;
        for (UUID id : ids) {
            try {
                resendInOwnTransaction(id, actorUserId);
                queued++;
            } catch (RuntimeException skipped) {
                // Resent meanwhile, out of scope, or blocked by an open request: left as it is.
            }
        }
        return queued;
    }

    private void resendInOwnTransaction(UUID id, Long actorUserId) {
        self().resendOrdinary(id, actorUserId);
    }

    @Transactional(readOnly = true)
    public Page<OutboundRequest> search(OutboundRequestState state, Long actionId, Long targetId, OutboundSubjectType subject,
                                        Long recordId, int page, int size) {
        return requestRepository.search(state, actionId, targetId, subject, recordId,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 500))));
    }

    /** The same rows for the Excel file, up to its own ceiling. */
    @Transactional(readOnly = true)
    public Page<OutboundRequest> search(OutboundRequestState state, Long actionId, Long targetId, OutboundSubjectType subject,
                                        Long recordId, org.springframework.data.domain.Pageable pageable) {
        return requestRepository.search(state, actionId, targetId, subject, recordId, pageable);
    }

    /** The newest request of each need — the need list's column. */
    @Transactional(readOnly = true)
    public Map<Long, OutboundRequest> latestForNeeds(Collection<Long> needIds) {
        Map<Long, OutboundRequest> latest = new LinkedHashMap<>();
        if (needIds == null || needIds.isEmpty()) {
            return latest;
        }
        for (OutboundRequest request : requestRepository.findLatestByNeedIds(Set.copyOf(needIds))) {
            latest.putIfAbsent(request.getNeedId(), request);
        }
        return latest;
    }

    /** Of these requests, the resendable ones whose system has moved to another server since. */
    @Transactional(readOnly = true)
    public Set<UUID> moved(Collection<OutboundRequest> requests) {
        Map<Long, String> origins = new HashMap<>();
        targetRepository.findAll().forEach(t -> origins.put(t.getId(), OutboundTargetService.origin(t.getUrl())));
        return requests.stream().filter(r -> r.getState().isResendable() && r.getTargetId() != null
                        && !Objects.equals(origins.get(r.getTargetId()), r.getDestination()))
                .map(OutboundRequest::getId).collect(Collectors.toSet());
    }

    @Transactional(readOnly = true)
    public long countFailed() {
        return requestRepository.countByState(OutboundRequestState.FAILED);
    }

    // ------------------------------------------------------------------ answers

    /** Checks the posted answers against the button's questions; returns them typed. */
    Map<String, Object> validateAnswers(List<Question> questions, Map<String, String> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, String> posted = raw == null ? Map.of() : raw;
        for (Question q : questions) {
            String value = posted.get(q.key());
            value = value == null ? "" : value.trim();
            if (value.isEmpty()) {
                if (q.required()) {
                    throw new IllegalArgumentException("«" + q.label() + "» را پر کنید.");
                }
                continue;
            }
            if (q.kind() == QuestionKind.DATE) {
                Long epoch = dateUtils.parseInput(value);
                if (epoch == null) {
                    throw new IllegalArgumentException("تاریخ «" + q.label() + "» نامعتبر است.");
                }
                out.put(q.key(), epoch);
            } else if (q.kind() == QuestionKind.CHOICE) {
                // The page posts the option's text; what the target receives for it is looked up here,
                // so a posted code is never trusted.
                OutboundActionDefinition.ChoiceAnswer choice = q.answerFor(value);
                if (choice == null) {
                    throw new IllegalArgumentException("گزینهٔ «" + q.label() + "» از فهرست نیست.");
                }
                out.put(q.key(), choice);
            } else if (q.kind() == QuestionKind.NUMBER) {
                java.math.BigDecimal number = OutboundActionDefinition.plainNumber(value);
                if (number == null) {
                    throw new IllegalArgumentException("«" + q.label() + "» باید عدد باشد (حداکثر ۱۸ رقم و ۹ رقم اعشار).");
                }
                out.put(q.key(), number);
            } else {
                if (value.length() > q.maxLength()) {
                    throw new IllegalArgumentException("«" + q.label() + "» حداکثر " + q.maxLength() + " نویسه است.");
                }
                out.put(q.key(), value);
            }
        }
        return out;
    }

    public static String shortId(UUID id) {
        return id == null ? "" : id.toString().substring(0, 8);
    }

    private static String limit(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    // A bulk resend runs each row in its own transaction through the proxy.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private OutboundRequestService selfProxy;

    private OutboundRequestService self() {
        return selfProxy;
    }
}
