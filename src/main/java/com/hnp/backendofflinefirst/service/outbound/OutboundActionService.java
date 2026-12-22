package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.service.alarm.SignedWebhookPost;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.OutboundActionRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.AnswerMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Question;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Buttons on a maintenance need that send a request to another system — «دکمه‌های ارتباط با
 * سامانه‌های دیگر» (V71). The label is the administrator's: «صدور درخواست کار», «درخواست کالا» …
 * The code knows only «an action on a need that sends a request to a target».
 *
 * <p>A change to what a button sends moves {@code mapping_version}; each request records the
 * version it was built with, so «why did request 812 carry no supervisor» has an answer after the
 * mapping changed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OutboundActionService {

    public static final int MAX_LABEL = 100;
    public static final int DEFAULT_ANSWER_BYTES = 4096;

    private final OutboundActionRepository actionRepository;
    private final OutboundTargetRepository targetRepository;
    private final AssetMaintenanceNeedRepository needRepository;
    private final UserRepository userRepository;
    private final NeedActionFacts facts;
    private final NeedActionBodies bodies;
    private final OutboundCredentialPolicy credentialPolicy;
    private final OutboundTargetService targetService;
    private final com.hnp.backendofflinefirst.service.MaintenanceNeedService needService;

    /** The add / edit form, already parsed into its parts. */
    public record Form(String label, Long targetId, boolean active, boolean oneOpen, Filters filters,
                       List<Question> questions, OutboundBodyShape bodyShape, BodyMapping bodyMapping,
                       AnswerMapping answerMapping, Integer answerMaxBytes) {}

    /** What the preview shows: the request as it would leave, nothing sent. */
    public record Preview(String url, Map<String, String> headers, String body, List<String> missingRequired,
                          String note, Long needId) {}

    @Transactional(readOnly = true)
    public List<OutboundAction> all() {
        return actionRepository.findAllByOrderByLabelAscIdAsc();
    }

    @Transactional(readOnly = true)
    public OutboundAction require(Long id) {
        return actionRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("دکمه پیدا نشد."));
    }

    @Transactional
    public OutboundAction create(Form form, Long actorUserId) {
        OutboundAction action = new OutboundAction();
        long now = System.currentTimeMillis();
        action.setCreatedAt(now);
        action.setCreatedByUserId(actorUserId);
        action.setMappingVersion(1);
        apply(action, form);
        action.setUpdatedAt(now);
        actionRepository.save(action);
        log.info("User {} created outbound action {} '{}' -> target {}", actorUserId, action.getId(),
                action.getLabel(), action.getTargetId());
        return action;
    }

    @Transactional
    public OutboundAction update(Long id, Form form, Long actorUserId) {
        OutboundAction action = require(id);
        List<Object> bodyBefore = bodyDefinition(action);
        apply(action, form);
        List<Object> bodyAfter = bodyDefinition(action);
        if (!Objects.equals(bodyBefore, bodyAfter)) {
            action.setMappingVersion(action.getMappingVersion() + 1);
        }
        action.setUpdatedAt(System.currentTimeMillis());
        actionRepository.save(action);
        log.info("User {} updated outbound action {} '{}' (mapping v{})", actorUserId, id, action.getLabel(),
                action.getMappingVersion());
        return action;
    }

    /**
     * Deletes a button. Its requests stay, with the label and target name they were sent under —
     * {@code action_id} becomes null — so the need's timeline still reads.
     */
    @Transactional
    public void delete(Long id, Long actorUserId) {
        OutboundAction action = require(id);
        actionRepository.delete(action);
        log.info("User {} deleted outbound action {} '{}'", actorUserId, id, action.getLabel());
    }

    /**
     * What decides the bytes a press sends. Compared as JSON, not as text: PostgreSQL returns jsonb
     * with its own spacing and key order, so a text comparison called every save a new version.
     */
    private static List<Object> bodyDefinition(OutboundAction action) {
        return List.of(String.valueOf(action.getBodyShape()),
                OutboundActionDefinition.read(action.getBodyMapping(), "{}"),
                OutboundActionDefinition.read(action.getQuestions(), "[]"));
    }

    private void apply(OutboundAction action, Form form) {
        String label = form.label() == null ? "" : form.label().trim();
        if (label.isEmpty() || label.length() > MAX_LABEL) {
            throw new IllegalArgumentException("عنوان دکمه لازم است و حداکثر ۱۰۰ نویسه دارد.");
        }
        if (form.targetId() == null || !targetRepository.existsById(form.targetId())) {
            throw new IllegalArgumentException("سامانهٔ مقصد را انتخاب کنید.");
        }
        applyBody(action, form.bodyShape(), form.questions(), form.bodyMapping());
        int answerBytes = form.answerMaxBytes() == null ? DEFAULT_ANSWER_BYTES : form.answerMaxBytes();
        if (answerBytes < 1024 || answerBytes > 65536) {
            throw new IllegalArgumentException("سقف پاسخ خوانده‌شده بین ۱۰۲۴ و ۶۵۵۳۶ بایت است.");
        }
        action.setLabel(label);
        action.setTargetId(form.targetId());
        action.setActive(form.active());
        action.setOneOpen(form.oneOpen());
        action.setFilters((form.filters() == null ? Filters.none() : form.filters()).toJson());
        action.setAnswerMapping((form.answerMapping() == null ? AnswerMapping.defaults() : form.answerMapping()).toJson());
        action.setAnswerMaxBytes(answerBytes);
    }

    /** The part of a button that decides its body — validated the same for a save and for a draft's preview. */
    private static void applyBody(OutboundAction action, OutboundBodyShape bodyShape, List<Question> asked, BodyMapping mapping) {
        OutboundBodyShape shape = bodyShape == null ? OutboundBodyShape.STANDARD : bodyShape;
        List<Question> questions = OutboundActionDefinition.validateQuestions(asked == null ? List.of() : asked);
        if (shape.hasMapping()) {
            if (shape == OutboundBodyShape.BOTH && mapping != null) {
                // The envelope is already at the top level; nesting it again under a key is not offered.
                mapping = mapping.rows().isEmpty() ? null : new BodyMapping(mapping.rows(), null);
            }
            if (mapping == null) {
                throw new IllegalArgumentException("برای «کلیدهای دلخواه» دست‌کم یک کلید اضافه کنید.");
            }
            if (shape == OutboundBodyShape.BOTH) {
                NeedActionBodies.requireOutsideEnvelope(mapping);
            }
            requireAnswersExist(mapping, questions);
            action.setBodyMapping(mapping.toJson());
        } else {
            action.setBodyMapping(null);
        }
        action.setQuestions(OutboundActionDefinition.questionsToJson(questions));
        action.setBodyShape(shape);
    }

    /** A row sending {@code answers.x} needs a question {@code x}; otherwise it is always empty. */
    private static void requireAnswersExist(BodyMapping mapping, List<Question> questions) {
        for (var row : mapping.rows()) {
            if (row.field() != null && row.field().startsWith("answers.")) {
                String key = OutboundCatalogue.answerKey(row.field());
                Question question = questions.stream().filter(q -> q.key().equals(key)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("ردیف «" + row.path() + "» پاسخ پرسش «" + key
                                + "» را می‌فرستد، ولی چنین پرسشی تعریف نشده است."));
                if (row.field().endsWith(OutboundCatalogue.ANSWER_LABEL)
                        && question.kind() != OutboundActionDefinition.QuestionKind.CHOICE) {
                    throw new IllegalArgumentException("ردیف «" + row.path() + "» متن گزینهٔ پرسش «" + question.label()
                            + "» را می‌فرستد، ولی این پرسش «انتخاب از فهرست» نیست.");
                }
            }
        }
    }

    // ------------------------------------------------------------------ the preview

    /**
     * The request exactly as a press on this need would build it now — URL, headers with every
     * secret masked, and the body — with nothing sent and nothing stored. Without a need, the
     * newest live need the button would show on is used; with none, the newest need at all. Either
     * way only a need the viewer may see: the preview carries its description and its asset.
     */
    @Transactional(readOnly = true)
    public Preview preview(Long actionId, Long needId, User viewer) {
        OutboundAction action = require(actionId);
        OutboundTarget target = targetService.require(action.getTargetId());
        AssetMaintenanceNeed need = needId != null ? needService.requireVisible(needId) : sampleNeed(action);
        NeedActionFacts.Facts f = sampleFacts(action, need, viewer);
        NeedActionBodies.Built built = bodies.build(f, action.getBodyShape(), action.getBodyMapping());
        ObjectNode body = built.body();
        List<String> missing = built.missingRequired();
        String note = built.note();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json; charset=utf-8");
        headers.put("X-Event-Id", f.get("request.id").toString());
        headers.put("X-Event-Type", NeedActionBodies.EVENT_TYPE);
        headers.put("X-Webhook-Timestamp", "(زمان هر تلاش)");
        headers.put("X-Webhook-Signature", "sha256=… (با رمز امضای سامانهٔ مقصد)");
        for (var header : OutboundCredentialPolicy.maskedHeadersFor(target, targetService.headers(target.getId()))) {
            headers.put(header.getKey(), header.getValue());
        }
        return new Preview(target.getUrl(), headers, body.toPrettyString(), missing, note, need.getId());
    }

    /** The body part of a preview: what an unsaved form would send. */
    public record Draft(String body, String ownKeys, List<String> missingRequired, String note, Long needId) {}

    /**
     * The body of a button still being written, built by the same code as a press on a need the
     * viewer may see. The form's live preview: nothing is sent and nothing is stored.
     */
    @Transactional(readOnly = true)
    public Draft previewDraft(String label, OutboundBodyShape shape, List<Question> questions, BodyMapping mapping,
                              Long needId, User viewer) {
        OutboundAction draft = new OutboundAction();
        draft.setLabel(label == null || label.isBlank() ? "—" : label.trim());
        applyBody(draft, shape, questions, mapping);
        AssetMaintenanceNeed need = needId != null ? needService.requireVisible(needId) : sampleNeed(draft);
        NeedActionBodies.Built built = bodies.build(sampleFacts(draft, need, viewer), draft.getBodyShape(), draft.getBodyMapping());
        String ownKeys = null;
        if (draft.getBodyShape() == OutboundBodyShape.BOTH) {
            // The envelope is a page long; the panel shows what the administrator is writing first.
            var own = built.body().deepCopy();
            own.remove(NeedActionBodies.STANDARD_TOP_KEYS);
            ownKeys = own.toPrettyString();
        }
        return new Draft(built.body().toPrettyString(), ownKeys, built.missingRequired(), built.note(), need.getId());
    }

    /** A need's facts with sample answers, as if the viewer pressed the button now. */
    private NeedActionFacts.Facts sampleFacts(OutboundAction action, AssetMaintenanceNeed need, User viewer) {
        if (need == null) {
            throw new IllegalStateException("هنوز هیچ نیاز نگهداری ثبت نشده است که پیش‌نمایش روی آن ساخته شود.");
        }
        Map<String, Object> answers = new LinkedHashMap<>();
        for (Question q : OutboundActionDefinition.parseQuestions(action.getQuestions())) {
            answers.put(q.key(), switch (q.kind()) {
                case DATE -> System.currentTimeMillis();
                case CHOICE -> q.answerFor(q.choices().getFirst().label());
                case NUMBER -> java.math.BigDecimal.ONE;
                default -> q.prefill() == OutboundActionDefinition.Prefill.NEED_DESCRIPTION
                        && need.getDescription() != null ? need.getDescription() : "(" + q.label() + ")";
            });
        }
        return facts.gather(need, action, UUID.randomUUID(), System.currentTimeMillis(), viewer, answers);
    }

    // ------------------------------------------------------------------ trying an answer

    /** What a sample answer would do to a request, in the words the panel uses. */
    public record AnswerTrial(String state, String badge, String explanation, String externalId, String url, String message) {}

    /**
     * Reads a sample answer exactly as the delivery would ({@link NeedActionDelivery#read}), so an
     * administrator sees what the pointers find before a real request depends on them.
     */
    public static AnswerTrial tryAnswer(AnswerMapping mapping, int status, String body, String headerValue, int maxBytes) {
        if (status < 100 || status > 599) {
            throw new IllegalArgumentException("کد پاسخ HTTP بین ۱۰۰ و ۵۹۹ است.");
        }
        byte[] bytes = (body == null ? "" : body).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        boolean tooLong = bytes.length > maxBytes;
        boolean delivered = status >= 200 && status < 300;
        Map<String, List<String>> headers = mapping.externalIdHeader() == null || headerValue == null || headerValue.isBlank()
                ? Map.of() : Map.of(mapping.externalIdHeader(), List.of(headerValue.trim()));
        NeedActionDelivery.Outcome outcome = NeedActionDelivery.read(new SignedWebhookPost.Response(delivered, status,
                delivered ? null : "HTTP " + status, tooLong ? new byte[0] : bytes, tooLong,
                java.net.http.HttpHeaders.of(headers, (name, value) -> true)), mapping);
        if (outcome.state() == null) {
            return new AnswerTrial("دوباره تلاش می‌شود", "bg-warning text-dark",
                    "سامانهٔ مقصد پاسخ‌گو نبوده است؛ درخواست در صف می‌ماند و خودکار دوباره فرستاده می‌شود.", null, null, null);
        }
        String explanation = switch (outcome.state()) {
            case ACCEPTED -> "شماره پیدا شد و روی نیاز نشان داده می‌شود.";
            case SENT -> tooLong ? "درخواست رسیده است، ولی پاسخ از سقف خوانده‌شده بزرگ‌تر است و خوانده نمی‌شود."
                    : "درخواست رسیده است، ولی شماره‌ای در پاسخ پیدا نشد.";
            default -> outcome.error();
        };
        return new AnswerTrial(outcome.state().labelFa(), outcome.state().badge(), explanation,
                outcome.externalId(), outcome.externalUrl(), outcome.externalMessage());
    }

    private AssetMaintenanceNeed sampleNeed(OutboundAction action) {
        Filters filters = Filters.parse(action.getFilters());
        List<AssetMaintenanceNeed> recent = needRepository.findTop50ByOrderByIdDesc().stream()
                .filter(needService::isInScope).toList();
        return recent.stream().filter(filters::matches).findFirst()
                .orElse(recent.isEmpty() ? null : recent.getFirst());
    }

    @Transactional(readOnly = true)
    public Map<Long, String> targetNames() {
        Map<Long, String> names = new LinkedHashMap<>();
        targetRepository.findAllByOrderByNameAsc().forEach(t -> names.put(t.getId(), t.getName()));
        return names;
    }

    @Transactional(readOnly = true)
    public User user(Long id) {
        return id == null ? null : userRepository.findById(id).orElse(null);
    }
}
