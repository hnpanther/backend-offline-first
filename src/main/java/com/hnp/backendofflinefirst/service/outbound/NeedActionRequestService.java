package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.domain.NeedActionRequestState;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.NeedActionRequest;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.NeedActionRequestRepository;
import com.hnp.backendofflinefirst.repository.OutboundActionRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pressing a button on a maintenance need (V71): the request is built, stored and put on the
 * need's timeline in one transaction, and sent after the commit by {@link NeedActionDelivery}.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>Everything is checked again at the press: the button is active, its target exists and is
 *       active, the need is visible to the person and live, and the button's filters still match.
 *       A page open for an hour cannot send for a need cancelled meanwhile.</li>
 *   <li>The body is built now and stored. A retry sends the same bytes; the need edited later does
 *       not change a request already made.</li>
 *   <li>An exclusive button («فقط یک درخواست باز») refuses a second press while one is queued,
 *       sent or accepted — the partial unique index is the last word, so two people pressing at
 *       once get one request and one clear message.</li>
 *   <li>Nothing a request does, and nothing that comes back, moves the need.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NeedActionRequestService {

    public static final int MAX_NOTE = 500;

    private final NeedActionRequestRepository requestRepository;
    private final OutboundActionRepository actionRepository;
    private final OutboundTargetRepository targetRepository;
    private final UserRepository userRepository;
    private final MaintenanceNeedService needService;
    private final NeedActionFacts facts;
    private final NeedActionBodies bodies;
    private final DateUtils dateUtils;
    private final NeedActionDelivery delivery;

    /** A button the need page shows, with its questions ready for the form. */
    public record Available(OutboundAction action, String targetName, List<Question> questions,
                            NeedActionRequest openRequest) {}

    /** The buttons this need offers now. Empty for a closed need. */
    @Transactional(readOnly = true)
    public List<Available> availableFor(AssetMaintenanceNeed need) {
        if (need == null || need.getState() == null || !need.getState().isLive()) {
            return List.of();
        }
        Map<Long, OutboundTarget> targets = new HashMap<>();
        targetRepository.findAll().forEach(t -> targets.put(t.getId(), t));
        List<NeedActionRequest> requests = requestRepository.findByNeedIdOrderByRequestedAtDesc(need.getId());
        List<Available> out = new ArrayList<>();
        for (OutboundAction action : actionRepository.findByActiveTrueOrderByLabelAscIdAsc()) {
            OutboundTarget target = targets.get(action.getTargetId());
            if (target == null || !target.isActive() || !Filters.parse(action.getFilters()).matches(need)) {
                continue;
            }
            NeedActionRequest open = action.isOneOpen() ? requests.stream()
                    .filter(r -> action.getId().equals(r.getActionId()) && r.getState().isOpen())
                    .findFirst().orElse(null) : null;
            out.add(new Available(action, target.getName(),
                    OutboundActionDefinition.parseQuestions(action.getQuestions()), open));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<NeedActionRequest> forNeed(Long needId) {
        return requestRepository.findByNeedIdOrderByRequestedAtDesc(needId);
    }

    /**
     * Presses a button.
     *
     * @param rawAnswers question key → what the form posted
     * @throws IllegalArgumentException / IllegalStateException with a Persian message for the page
     */
    @Transactional
    public NeedActionRequest press(Long needId, Long actionId, Map<String, String> rawAnswers, Long actorUserId) {
        AssetMaintenanceNeed need = needService.requireVisibleForUpdate(needId);
        OutboundAction action = actionRepository.findById(actionId)
                .orElseThrow(() -> new IllegalArgumentException("این دکمه دیگر وجود ندارد."));
        if (!action.isActive()) {
            throw new IllegalStateException("این دکمه غیرفعال شده است.");
        }
        OutboundTarget target = targetRepository.findById(action.getTargetId())
                .orElseThrow(() -> new IllegalStateException("سامانهٔ مقصد این دکمه حذف شده است."));
        if (!target.isActive()) {
            throw new IllegalStateException("سامانهٔ مقصد «" + target.getName() + "» غیرفعال است.");
        }
        if (!need.getState().isLive()) {
            throw new IllegalStateException("این نیاز نگهداری بسته شده است؛ درخواستی برای آن فرستاده نمی‌شود.");
        }
        if (!Filters.parse(action.getFilters()).matches(need)) {
            throw new IllegalStateException("این دکمه برای این نیاز در دسترس نیست.");
        }
        if (action.isOneOpen()) {
            requestRepository.findOpen(action.getId(), need.getId()).ifPresent(open -> {
                throw new IllegalStateException("درخواست باز دیگری با شمارهٔ " + shortId(open.getId())
                        + " برای این نیاز وجود دارد (" + open.getState().labelFa() + ").");
            });
        }
        List<Question> questions = OutboundActionDefinition.parseQuestions(action.getQuestions());
        Map<String, Object> answers = validateAnswers(questions, rawAnswers);
        User requester = userRepository.findById(actorUserId)
                .orElseThrow(() -> new IllegalStateException("کاربر پیدا نشد."));

        UUID requestId = UUID.randomUUID();
        long now = System.currentTimeMillis();
        NeedActionFacts.Facts f = facts.gather(need, action, requestId, now, requester, answers);
        NeedActionBodies.Built built = bodies.build(f, action.getBodyShape(), action.getBodyMapping());
        if (!built.missingRequired().isEmpty()) {
            throw new IllegalStateException("این اطلاعات لازم سامانهٔ مقصد خالی است: "
                    + String.join("، ", built.missingRequired()) + ". اول آن را کامل کنید.");
        }
        ObjectNode body = built.body();
        String note = built.note();

        NeedActionRequest request = new NeedActionRequest();
        request.setId(requestId);
        request.setActionId(action.getId());
        request.setActionLabel(action.getLabel());
        request.setTargetId(target.getId());
        request.setTargetName(target.getName());
        request.setNeedId(need.getId());
        request.setState(NeedActionRequestState.QUEUED);
        request.setExclusive(action.isOneOpen());
        request.setAnswers(OutboundActionDefinition.JSON.valueToTree(answers).toString());
        request.setBody(body.toString());
        request.setBodyShape(action.getBodyShape());
        request.setMappingVersion(action.getMappingVersion());
        request.setRequestedByUserId(actorUserId);
        request.setRequestedAt(now);
        request.setAttempts(0);
        request.setNextAttemptAt(now);
        request.setNote(limit(note, MAX_NOTE));
        request.setUpdatedAt(now);
        try {
            requestRepository.saveAndFlush(request);
        } catch (DataIntegrityViolationException e) {
            // Two presses at once: the partial unique index let one through.
            throw new IllegalStateException("درخواست باز دیگری برای این نیاز همین حالا ثبت شد؛ صفحه را تازه کنید.");
        }
        needService.recordEvent(need, MaintenanceNeedEventType.ACTION_REQUESTED,
                action.getLabel() + " → " + target.getName() + " (درخواست " + shortId(requestId) + ")"
                        + (note == null ? "" : " — " + note), actorUserId);
        log.info("User {} requested '{}' for need {} -> target {} (request {})", actorUserId, action.getLabel(),
                need.getId(), target.getId(), requestId);
        afterCommit(delivery::nudge);
        return request;
    }

    /**
     * Sends a FAILED or REJECTED request again — the same id and the same body, so a target that
     * did receive it the first time can tell it is a repeat. An exclusive button's request is not
     * resent while another of its requests on the need is open.
     */
    @Transactional
    public NeedActionRequest resend(UUID requestId, Long actorUserId) {
        // Locked before the need, the same order as the delivery and a reported status.
        NeedActionRequest request = requestRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> new IllegalArgumentException("درخواست پیدا نشد."));
        if (!request.getState().isResendable()) {
            throw new IllegalStateException("فقط درخواستی که ناموفق یا رد شده است دوباره فرستاده می‌شود.");
        }
        if (request.getTargetId() == null || !targetRepository.existsById(request.getTargetId())) {
            throw new IllegalStateException("سامانهٔ مقصد این درخواست حذف شده است و نمی‌توان آن را دوباره فرستاد.");
        }
        AssetMaintenanceNeed need = needService.requireVisibleForUpdate(request.getNeedId());
        // The same rule as a press: a closed need sends nothing. Without it a resend — or the
        // bulk «resend every failed request» of a target — would raise a work order for
        // equipment already dealt with, and write its answer onto a closed need's timeline.
        if (!need.getState().isLive()) {
            throw new IllegalStateException("این نیاز نگهداری بسته شده است؛ درخواستی برای آن فرستاده نمی‌شود.");
        }
        if (request.isExclusive() && request.getActionId() != null) {
            requestRepository.findOpen(request.getActionId(), request.getNeedId())
                    .filter(open -> !open.getId().equals(request.getId()))
                    .ifPresent(open -> {
                        throw new IllegalStateException("درخواست باز دیگری با شمارهٔ " + shortId(open.getId())
                                + " برای این نیاز وجود دارد.");
                    });
        }
        long now = System.currentTimeMillis();
        request.setState(NeedActionRequestState.QUEUED);
        request.setAttempts(0);
        request.setNextAttemptAt(now);
        request.setLastError(null);
        request.setUpdatedAt(now);
        try {
            requestRepository.saveAndFlush(request);
        } catch (DataIntegrityViolationException e) {
            throw new IllegalStateException("درخواست باز دیگری برای این نیاز همین حالا ثبت شد؛ صفحه را تازه کنید.");
        }
        needService.recordEvent(need, MaintenanceNeedEventType.ACTION_RESENT,
                request.getActionLabel() + " → " + request.getTargetName() + " (درخواست " + shortId(requestId) + ")",
                actorUserId);
        afterCommit(delivery::nudge);
        return request;
    }

    /** The most «ارسال دوبارهٔ همهٔ ناموفق‌ها» resends in one press. */
    public static final int MAX_BULK_RESEND = 500;

    /**
     * Resends every FAILED request (of one target, or all) the actor may see, oldest first. A
     * REJECTED one is left: the target refused it, and a person should read why before it goes again.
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
        self().resend(id, actorUserId);
    }

    @Transactional(readOnly = true)
    public Page<NeedActionRequest> search(NeedActionRequestState state, Long actionId, Long targetId, Long needId,
                                          int page, int size) {
        return requestRepository.search(state, actionId, targetId, needId,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 500))));
    }

    /** The same rows for the Excel file, up to its own ceiling. */
    @Transactional(readOnly = true)
    public Page<NeedActionRequest> search(NeedActionRequestState state, Long actionId, Long targetId, Long needId,
                                          org.springframework.data.domain.Pageable pageable) {
        return requestRepository.search(state, actionId, targetId, needId, pageable);
    }

    /** The newest request of each need — the need list's column. */
    @Transactional(readOnly = true)
    public Map<Long, NeedActionRequest> latestForNeeds(Collection<Long> needIds) {
        Map<Long, NeedActionRequest> latest = new LinkedHashMap<>();
        if (needIds == null || needIds.isEmpty()) {
            return latest;
        }
        for (NeedActionRequest request : requestRepository.findByNeedIds(Set.copyOf(needIds))) {
            latest.putIfAbsent(request.getNeedId(), request);
        }
        return latest;
    }

    @Transactional(readOnly = true)
    public long countFailed() {
        return requestRepository.countByState(NeedActionRequestState.FAILED);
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
    private NeedActionRequestService selfProxy;

    private NeedActionRequestService self() {
        return selfProxy;
    }
}
