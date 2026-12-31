package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.service.alarm.SignedWebhookPost;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.OutboundActionRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.repository.RolePermissionRepository;
import com.hnp.backendofflinefirst.repository.RoleRepository;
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
import java.util.Set;
import java.util.UUID;

/**
 * Buttons that send a request about a record to another system — «دکمه‌های ارتباط با سامانه‌های
 * دیگر» (V71 a maintenance need; V89 a filing, a round, one asset of a round, an asset). The label is
 * the administrator's: «صدور درخواست کار», «درخواست کالا» … The code knows only «an action on a
 * record that sends a request to a target», who sees it, and where.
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
    private final FormDefinitionRepository formRepository;
    private final RoleRepository roleRepository;
    private final RolePermissionRepository rolePermissionRepository;
    private final UserRepository userRepository;
    private final ActionSubjects subjects;
    private final OutboundFacts facts;
    private final OutboundBodies bodies;
    private final OutboundCredentialPolicy credentialPolicy;
    private final OutboundTargetService targetService;

    /**
     * Where a button is shown and to whom.
     *
     * @param formId   the form whose filings show it; only for {@code FORM_SUBMISSION}
     * @param allRoles everybody who holds the press permission; false: only {@code roleIds}
     */
    public record Shown(OutboundSubjectType subject, Long formId, boolean onPanel, boolean onTablet, boolean allRoles,
                        List<Long> roleIds) {

        /** As every button was before V89: a maintenance need, on the panel, for whoever may press. */
        public static final Shown ON_NEEDS = new Shown(OutboundSubjectType.MAINTENANCE_NEED, null, true, false, true, List.of());

        public Shown {
            roleIds = roleIds == null ? List.of() : roleIds.stream().filter(Objects::nonNull).distinct().toList();
        }
    }

    /**
     * The add / edit form, already parsed into its parts.
     *
     * @param sentFields keys of the record's own answers the standard envelope carries
     */
    public record Form(Shown shown, String label, Long targetId, boolean active, boolean oneOpen, Filters filters,
                       List<Question> questions, OutboundBodyShape bodyShape, BodyMapping bodyMapping,
                       AnswerMapping answerMapping, Integer answerMaxBytes, List<String> sentFields) {}

    /** What the preview shows: the request as it would leave, nothing sent. */
    public record Preview(String url, Map<String, String> headers, String body, List<String> missingRequired,
                          String note, Long recordId) {}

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
        OutboundSubjectType subject = form.shown() == null ? null : form.shown().subject();
        if (subject == null) {
            throw new IllegalArgumentException("محل دکمه را انتخاب کنید.");
        }
        action.setSubject(subject);
        apply(action, form);
        action.setUpdatedAt(now);
        actionRepository.save(action);
        saveRoles(action, form.shown());
        log.info("User {} created outbound action {} '{}' -> target {}", actorUserId, action.getId(),
                action.getLabel(), action.getTargetId());
        return action;
    }

    @Transactional
    public OutboundAction update(Long id, Form form, Long actorUserId) {
        OutboundAction action = require(id);
        if (form.shown() != null && form.shown().subject() != null && form.shown().subject() != action.getSubject()) {
            throw new IllegalArgumentException("محل دکمه بعد از ساخت عوض نمی‌شود، چون درخواست‌های قبلی به همان محل تعلق دارند. دکمهٔ دیگری بسازید.");
        }
        List<Object> bodyBefore = bodyDefinition(action);
        apply(action, form);
        List<Object> bodyAfter = bodyDefinition(action);
        if (!Objects.equals(bodyBefore, bodyAfter)) {
            action.setMappingVersion(action.getMappingVersion() + 1);
        }
        action.setUpdatedAt(System.currentTimeMillis());
        actionRepository.save(action);
        saveRoles(action, form.shown());
        log.info("User {} updated outbound action {} '{}' (mapping v{})", actorUserId, id, action.getLabel(),
                action.getMappingVersion());
        return action;
    }

    private void saveRoles(OutboundAction action, Shown shown) {
        actionRepository.flush();
        actionRepository.removeRoles(action.getId());
        if (!action.isAllRoles()) {
            actionRepository.addRoles(action.getId(), shown.roleIds());
        }
    }

    /** The roles chosen for a button; empty also for one shown to every holder of the permission. */
    @Transactional(readOnly = true)
    public List<Long> roleIds(Long actionId) {
        return actionRepository.roleIds(actionId);
    }

    /** Every button's chosen roles at once, for the list. */
    @Transactional(readOnly = true)
    public Map<Long, List<Long>> roleIdsByAction() {
        Map<Long, List<Long>> out = new LinkedHashMap<>();
        for (Object[] link : actionRepository.allRoleLinks()) {
            out.computeIfAbsent(((Number) link[0]).longValue(), id -> new java.util.ArrayList<>()).add(((Number) link[1]).longValue());
        }
        return out;
    }

    /** One role as the button's form offers it, and whether it could press such a button at all. */
    public record RoleOption(Long id, String name, boolean panel, boolean tablet) {}

    @Transactional(readOnly = true)
    public List<RoleOption> roleOptions(OutboundSubjectType subject) {
        Set<Long> panel = rolePermissionRepository.findRoleIdsByPermissionCode(subject.panelPermission());
        Set<Long> tablet = subject.mayBeOnTablet()
                ? rolePermissionRepository.findRoleIdsByPermissionCode(subject.tabletPermission()) : Set.of();
        return roleRepository.findAllByOrderByCodeAsc().stream()
                .map(r -> new RoleOption(r.getId(), r.getName() == null || r.getName().isBlank() ? r.getCode() : r.getName(),
                        panel.contains(r.getId()), tablet.contains(r.getId()))).toList();
    }

    /**
     * Deletes a button. Its requests stay, with the label and target name they were sent under —
     * {@code action_id} becomes null — so the record's history still reads.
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
                OutboundActionDefinition.read(action.getSentFields(), "[]"),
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
        applyShown(action, form.shown() == null ? Shown.ON_NEEDS : form.shown());
        Filters filters = (form.filters() == null ? Filters.none() : form.filters()).forSubject(action.getSubject());
        requireReachable(action, filters);
        applyBody(action, form.bodyShape(), form.questions(), form.bodyMapping(), form.sentFields());
        int answerBytes = form.answerMaxBytes() == null ? DEFAULT_ANSWER_BYTES : form.answerMaxBytes();
        if (answerBytes < 1024 || answerBytes > 65536) {
            throw new IllegalArgumentException("سقف پاسخ خوانده‌شده بین ۱۰۲۴ و ۶۵۵۳۶ بایت است.");
        }
        action.setLabel(label);
        action.setTargetId(form.targetId());
        action.setActive(form.active());
        action.setOneOpen(form.oneOpen());
        action.setFilters(filters.toJson());
        action.setAnswerMapping((form.answerMapping() == null ? AnswerMapping.defaults() : form.answerMapping()).toJson());
        action.setAnswerMaxBytes(answerBytes);
    }

    private void applyShown(OutboundAction action, Shown shown) {
        OutboundSubjectType subject = action.getSubject();
        boolean onForm = subject == OutboundSubjectType.FORM_SUBMISSION;
        if (onForm && (shown.formId() == null || !formRepository.existsById(shown.formId()))) {
            throw new IllegalArgumentException("فرمی را که دکمه روی آن دیده می‌شود انتخاب کنید.");
        }
        // A control the form hides still posts its value: the tablet has no page for these two.
        boolean onTablet = shown.onTablet() && subject.mayBeOnTablet();
        if (!shown.onPanel() && !onTablet) {
            throw new IllegalArgumentException("دکمه باید دست‌کم در یکی از «پنل» یا «تبلت» دیده شود.");
        }
        if (!shown.allRoles() && shown.roleIds().isEmpty()) {
            throw new IllegalArgumentException("دست‌کم یک نقش را انتخاب کنید، یا «همهٔ نقش‌هایی که اجازهٔ زدن دکمه را دارند» را بزنید.");
        }
        action.setFormDefinitionId(onForm ? shown.formId() : null);
        action.setOnPanel(shown.onPanel());
        action.setOnTablet(onTablet);
        action.setAllRoles(shown.allRoles());
    }

    /** Refuses a condition that could never hold, which would hide the button with no sign of why. */
    private void requireReachable(OutboundAction action, Filters filters) {
        if (action.getSubject() != OutboundSubjectType.FORM_SUBMISSION
                || filters.offered() != OutboundActionDefinition.Offered.AFTER_APPROVAL) {
            return;
        }
        FormDefinition form = formRepository.findById(action.getFormDefinitionId()).orElseThrow();
        if (FormApprovalPolicy.NONE.name().equals(form.getApprovalPolicy())) {
            throw new IllegalArgumentException("این فرم مرحلهٔ تأیید ندارد؛ «بعد از ثبت نهایی» را انتخاب کنید.");
        }
    }

    /** The part of a button that decides its body — validated the same for a save and for a draft's preview. */
    private static void applyBody(OutboundAction action, OutboundBodyShape bodyShape, List<Question> asked, BodyMapping mapping,
                                  List<String> sentFields) {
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
                OutboundBodies.requireOutsideEnvelope(mapping);
            }
            requireAnswersExist(mapping, questions);
            requireOffered(mapping, action.getSubject());
            action.setBodyMapping(mapping.toJson());
        } else {
            action.setBodyMapping(null);
        }
        action.setQuestions(OutboundActionDefinition.questionsToJson(questions));
        action.setBodyShape(shape);
        action.setSentFields(OutboundActionDefinition.JSON.valueToTree(action.getSubject().hasFields()
                ? OutboundActionDefinition.sentFields(sentFields) : List.of()).toString());
    }

    /** A row naming a fact another kind of record has would always be empty. */
    private static void requireOffered(BodyMapping mapping, OutboundSubjectType subject) {
        for (var row : mapping.rows()) {
            if (row.field() != null && !OutboundCatalogue.isOffered(row.field(), subject)) {
                throw new IllegalArgumentException("ردیف «" + row.path() + "»: «" + OutboundCatalogue.labelOf(row.field())
                        + "» روی «" + subject.labelFa() + "» وجود ندارد.");
            }
        }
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

    /**
     * Refuses to disable, delete or rename a form field that a button asks about or sends: its condition
     * could then never hold, or its body would leave without that answer, with nobody told.
     */
    @Transactional(readOnly = true)
    public void requireFormFieldUnused(Long formId, String key, String label) {
        for (OutboundAction action : actionRepository.findByFormDefinitionIdOrderByLabelAscIdAsc(formId)) {
            if (usedFields(action).stream().anyMatch(used -> used.equalsIgnoreCase(key))) {
                throw new IllegalArgumentException("فیلد «" + label + "» در دکمهٔ «" + action.getLabel()
                        + "» از «ارتباط با سامانه‌های دیگر» به کار رفته است؛ اول آن را از دکمه بردارید.");
            }
        }
    }

    private static Set<String> usedFields(OutboundAction action) {
        Set<String> keys = new java.util.HashSet<>(OutboundActionDefinition.parseSentFields(action.getSentFields()));
        Filters.parse(action.getFilters()).conditions().forEach(condition -> keys.add(condition.field()));
        if (action.getBodyMapping() != null) {
            BodyMapping.parse(action.getBodyMapping()).rows().stream().map(OutboundActionDefinition.BodyRow::field)
                    .filter(OutboundCatalogue::isField).map(OutboundCatalogue::fieldKey).forEach(keys::add);
        }
        return keys;
    }

    // ------------------------------------------------------------------ the preview

    /**
     * The request exactly as a press on this record would build it now — URL, headers with every
     * secret masked, and the body — with nothing sent and nothing stored. Without a record, the
     * newest open one the button would show on is used; with none, the newest at all. Either way only
     * a record the viewer may see: the preview carries its content.
     */
    @Transactional(readOnly = true)
    public Preview preview(Long actionId, Long recordId, User viewer) {
        OutboundAction action = require(actionId);
        OutboundTarget target = targetService.require(action.getTargetId());
        ActionRecord record = sample(action, recordId);
        OutboundFacts.Facts f = sampleFacts(action, record, viewer);
        OutboundBodies.Built built = bodies.build(f, action.getBodyShape(), action.getBodyMapping());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json; charset=utf-8");
        headers.put("X-Event-Id", f.get("request.id").toString());
        headers.put("X-Event-Type", action.getSubject().eventType());
        headers.put("X-Webhook-Timestamp", "(زمان هر تلاش)");
        headers.put("X-Webhook-Signature", "sha256=… (با رمز امضای سامانهٔ مقصد)");
        for (var header : OutboundCredentialPolicy.maskedHeadersFor(target, targetService.headers(target.getId()))) {
            headers.put(header.getKey(), header.getValue());
        }
        return new Preview(target.getUrl(), headers, built.body().toPrettyString(), built.missingRequired(), built.note(), record.id());
    }

    /** The body part of a preview: what an unsaved form would send. */
    public record Draft(String body, String ownKeys, List<String> missingRequired, String note, Long recordId) {}

    /** What the live preview needs of a form that is still being written. */
    public record DraftForm(OutboundSubjectType subject, Long formId, String label, OutboundBodyShape shape,
                            List<Question> questions, BodyMapping mapping, List<String> sentFields, Filters filters) {}

    /**
     * The body of a button still being written, built by the same code as a press on a record the
     * viewer may see. The form's live preview: nothing is sent and nothing is stored.
     */
    @Transactional(readOnly = true)
    public Draft previewDraft(DraftForm form, Long recordId, User viewer) {
        OutboundAction draft = new OutboundAction();
        draft.setSubject(form.subject() == null ? OutboundSubjectType.MAINTENANCE_NEED : form.subject());
        draft.setLabel(form.label() == null || form.label().isBlank() ? "—" : form.label().trim());
        if (draft.getSubject() == OutboundSubjectType.FORM_SUBMISSION && form.formId() == null) {
            throw new IllegalArgumentException("برای پیش‌نمایش، اول فرم را انتخاب کنید.");
        }
        draft.setFormDefinitionId(form.formId());
        draft.setFilters((form.filters() == null ? Filters.none() : form.filters()).forSubject(draft.getSubject()).toJson());
        applyBody(draft, form.shape(), form.questions(), form.mapping(), form.sentFields());
        ActionRecord record = sample(draft, recordId);
        OutboundBodies.Built built = bodies.build(sampleFacts(draft, record, viewer), draft.getBodyShape(), draft.getBodyMapping());
        String ownKeys = null;
        if (draft.getBodyShape() == OutboundBodyShape.BOTH) {
            // The envelope is a page long; the panel shows what the administrator is writing first.
            var own = built.body().deepCopy();
            own.remove(OutboundBodies.STANDARD_TOP_KEYS);
            ownKeys = own.toPrettyString();
        }
        return new Draft(built.body().toPrettyString(), ownKeys, built.missingRequired(), built.note(), record.id());
    }

    private ActionRecord sample(OutboundAction action, Long recordId) {
        ActionSubject subject = subjects.of(action.getSubject());
        if (recordId != null) {
            ActionRecord record = subject.view(recordId);
            if (action.getFormDefinitionId() != null && !action.getFormDefinitionId().equals(record.formId())) {
                throw new IllegalArgumentException("این شماره به فرم دیگری تعلق دارد.");
            }
            return record;
        }
        Filters filters = Filters.parse(action.getFilters());
        List<ActionRecord> recent = subject.recent(action);
        return recent.stream().filter(r -> r.open() && subject.matches(r, filters)).findFirst()
                .orElseGet(() -> recent.stream().findFirst().orElseThrow(() -> new IllegalStateException(
                        "هنوز هیچ «" + action.getSubject().labelFa() + "» مناسبی ثبت نشده است که پیش‌نمایش روی آن ساخته شود.")));
    }

    /** A record's facts with sample answers, as if the viewer pressed the button now. */
    private OutboundFacts.Facts sampleFacts(OutboundAction action, ActionRecord record, User viewer) {
        ActionSubject subject = subjects.of(action.getSubject());
        UUID requestId = UUID.randomUUID();
        long now = System.currentTimeMillis();
        Map<String, Object> answers = new LinkedHashMap<>();
        for (Question q : OutboundActionDefinition.parseQuestions(action.getQuestions())) {
            answers.put(q.key(), switch (q.kind()) {
                case DATE -> now;
                case CHOICE -> q.answerFor(q.choices().getFirst().label());
                case NUMBER -> java.math.BigDecimal.ONE;
                default -> "(" + q.label() + ")";
            });
        }
        OutboundFacts.Facts f = facts.gather(subject, record, action, requestId, null, now, viewer, answers);
        for (Question q : OutboundActionDefinition.parseQuestions(action.getQuestions())) {
            if (q.prefill() == OutboundActionDefinition.Prefill.NEED_DESCRIPTION && f.get("need.description") != null) {
                answers.put(q.key(), f.get("need.description"));
            }
        }
        return new OutboundFacts.Facts(subject, f.values(), answers, f.unitId(), f.fields(), f.sentFields());
    }

    // ------------------------------------------------------------------ trying an answer

    /** What a sample answer would do to a request, in the words the panel uses. */
    public record AnswerTrial(String state, String badge, String explanation, String externalId, String url, String message) {}

    /**
     * Reads a sample answer exactly as the delivery would ({@link OutboundDelivery#read}), so an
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
        OutboundDelivery.Outcome outcome = OutboundDelivery.read(new SignedWebhookPost.Response(delivered, status,
                delivered ? null : "HTTP " + status, tooLong ? new byte[0] : bytes, tooLong,
                java.net.http.HttpHeaders.of(headers, (name, value) -> true)), mapping);
        if (outcome.state() == null) {
            return new AnswerTrial("دوباره تلاش می‌شود", "bg-warning text-dark",
                    "سامانهٔ مقصد پاسخ‌گو نبوده است؛ درخواست در صف می‌ماند و خودکار دوباره فرستاده می‌شود.", null, null, null);
        }
        String explanation = switch (outcome.state()) {
            case ACCEPTED -> "شماره پیدا شد و کنار درخواست نشان داده می‌شود.";
            case SENT -> tooLong ? "درخواست رسیده است، ولی پاسخ از سقف خوانده‌شده بزرگ‌تر است و خوانده نمی‌شود."
                    : "درخواست رسیده است، ولی شماره‌ای در پاسخ پیدا نشد.";
            default -> outcome.error();
        };
        return new AnswerTrial(outcome.state().labelFa(), outcome.state().badge(), explanation,
                outcome.externalId(), outcome.externalUrl(), outcome.externalMessage());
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
