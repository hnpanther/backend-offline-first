package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.AnswerCondition;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The four JSON parts of an outbound action (V71) — who sees the button, what it asks, what it
 * sends, and where the answer carries the number — parsed and validated in one place.
 *
 * <p>Each part is parsed by its own {@code parse} and written back by its own {@code toJson}; the
 * panel's form builds the same records, so what the panel would refuse a stored row cannot hold
 * either (the {@code FieldValidationSupport.build} pattern). Messages are in Persian: they are
 * shown to the administrator as they are.
 *
 * <p>Deliberately no expression anywhere: a value is a field from a closed catalogue or a
 * constant, a key path is dotted names, an answer is read with a JSON Pointer. A template language
 * would be a scripting and injection surface with a contract nobody owns (roadmap §66.2).
 */
public final class OutboundActionDefinition {

    static final ObjectMapper JSON = new ObjectMapper();

    public static final int MAX_QUESTIONS = 5;
    public static final int MAX_ROWS = 60;
    public static final int MAX_PATH_DEPTH = 4;
    public static final int MAX_CONSTANT_TEXT = 500;
    public static final int MAX_CHOICES = 20;
    public static final int MAX_CHOICE_TEXT = 100;
    public static final int MAX_MAPPED_VALUES = 50;
    public static final int MAX_SHORT_TEXT = 200;
    public static final int MAX_LONG_TEXT = 2000;
    static final Pattern KEY_SEGMENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]{0,63}");
    static final Pattern QUESTION_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,39}");
    /** A number a person types: bounded, no exponent, so it is written back exactly as it was read. */
    private static final Pattern PLAIN_NUMBER = Pattern.compile("[+-]?\\d{1,18}(\\.\\d{1,9})?");

    private OutboundActionDefinition() {
    }

    // ================================================================== who sees the button

    /** From when a submitted record offers the button. */
    public enum Offered {
        AFTER_SUBMIT("بعد از ثبت نهایی"), AFTER_APPROVAL("فقط بعد از تأیید سرپرست");

        private final String labelFa;

        Offered(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    public static final int MAX_CONDITIONS = 3;

    /**
     * Which records show the button. An empty list means «all»; every part that is set must hold. One
     * record for every kind: {@link #forSubject} drops what a kind has no use for, because a control the
     * form hides still posts its value.
     *
     * @param unitIds     the record's own unit, exactly (an asset: any unit that owns its place)
     * @param minSeverity {@code WARNING} or {@code DANGER}: the reading's verdict is at least this
     * @param conditions  questions about the record's own answers, all of which must hold
     */
    public record Filters(List<String> needTypes, List<Long> unitIds, List<String> priorities, List<String> states,
                          Offered offered, List<Long> categoryIds, List<Long> templateIds, List<Long> classIds,
                          String minSeverity, List<AnswerCondition> conditions) {

        /** A need's filters (V71). */
        public Filters(List<String> needTypes, List<Long> unitIds, List<String> priorities, List<String> states) {
            this(needTypes, unitIds, priorities, states, null, null, null, null, null, null);
        }

        public Filters {
            needTypes = clean(needTypes);
            unitIds = ids(unitIds);
            categoryIds = ids(categoryIds);
            templateIds = ids(templateIds);
            classIds = ids(classIds);
            offered = offered == null ? Offered.AFTER_SUBMIT : offered;
            minSeverity = minSeverity == null || minSeverity.isBlank() ? null : minSeverity.trim().toUpperCase(Locale.ROOT);
            if (minSeverity != null && !minSeverity.equals("WARNING") && !minSeverity.equals("DANGER")) {
                throw new IllegalArgumentException("شدت «" + minSeverity + "» شناخته نیست.");
            }
            conditions = conditions == null ? List.of() : List.copyOf(conditions);
            if (conditions.size() > MAX_CONDITIONS) {
                throw new IllegalArgumentException("هر دکمه حداکثر ۳ شرط روی پاسخ‌ها دارد.");
            }
            for (AnswerCondition condition : conditions) {
                condition.requireReadable(condition.field());
            }
            priorities = clean(priorities).stream().map(p -> p.toUpperCase(Locale.ROOT)).toList();
            states = clean(states).stream().map(s -> s.toUpperCase(Locale.ROOT)).toList();
            for (String priority : priorities) {
                if (enumOf(MaintenanceNeedPriority.class, priority) == null) {
                    throw new IllegalArgumentException("اولویت «" + priority + "» شناخته نیست.");
                }
            }
            for (String state : states) {
                MaintenanceNeedState parsed = MaintenanceNeedState.parse(state);
                if (parsed == null || !parsed.isLive()) {
                    throw new IllegalArgumentException("فقط وضعیت‌های باز (باز، در حال انجام) برای نمایش دکمه انتخاب می‌شوند.");
                }
            }
        }

        private static List<Long> ids(List<Long> raw) {
            return raw == null ? List.of() : raw.stream().filter(java.util.Objects::nonNull).distinct().toList();
        }

        public static Filters none() {
            return new Filters(List.of(), List.of(), List.of(), List.of());
        }

        /** The same filters with only the parts this kind of record can be asked about. */
        public Filters forSubject(OutboundSubjectType type) {
            boolean need = type == OutboundSubjectType.MAINTENANCE_NEED;
            boolean round = type == OutboundSubjectType.LOG_SHEET || type == OutboundSubjectType.LOG_SHEET_ASSET;
            boolean classed = type == OutboundSubjectType.LOG_SHEET_ASSET || type == OutboundSubjectType.ASSET;
            return new Filters(need ? needTypes : null, unitIds, need ? priorities : null, need ? states : null,
                    type.hasFields() ? offered : null, round ? categoryIds : null, round ? templateIds : null,
                    classed ? classIds : null, type == OutboundSubjectType.LOG_SHEET_ASSET ? minSeverity : null,
                    type.hasFields() ? conditions : null);
        }

        public boolean limited() {
            return !(needTypes.isEmpty() && unitIds.isEmpty() && priorities.isEmpty() && states.isEmpty()
                    && categoryIds.isEmpty() && templateIds.isEmpty() && classIds.isEmpty() && minSeverity == null
                    && conditions.isEmpty() && offered == Offered.AFTER_SUBMIT);
        }

        /** The unit list; every kind of record is asked this one the same way. */
        public boolean allowsUnit(Long unitId) {
            return unitIds.isEmpty() || (unitId != null && unitIds.contains(unitId));
        }

        public boolean allowsAnswers(Map<String, Object> answers) {
            return conditions.stream().allMatch(c -> c.holds(answers));
        }

        public static Filters parse(String json) {
            JsonNode node = read(json, "{}");
            List<AnswerCondition> conditions = new ArrayList<>();
            for (JsonNode condition : node.path("conditions")) {
                conditions.add(AnswerCondition.parse(JSON.convertValue(condition, Map.class)));
            }
            return new Filters(texts(node.get("needTypes")), longs(node.get("unitIds")),
                    texts(node.get("priorities")), texts(node.get("states")),
                    enumOf(Offered.class, text(node.get("offered"))), longs(node.get("categoryIds")),
                    longs(node.get("templateIds")), longs(node.get("classIds")), text(node.get("minSeverity")), conditions);
        }

        /** The four keys of V71 always; a later one only when it says something. */
        public String toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            node.set("needTypes", JSON.valueToTree(needTypes));
            node.set("unitIds", JSON.valueToTree(unitIds));
            node.set("priorities", JSON.valueToTree(priorities));
            node.set("states", JSON.valueToTree(states));
            if (offered != Offered.AFTER_SUBMIT) {
                node.put("offered", offered.name());
            }
            putIds(node, "categoryIds", categoryIds);
            putIds(node, "templateIds", templateIds);
            putIds(node, "classIds", classIds);
            if (minSeverity != null) {
                node.put("minSeverity", minSeverity);
            }
            if (!conditions.isEmpty()) {
                node.set("conditions", JSON.valueToTree(conditions.stream().map(AnswerCondition::toMap).toList()));
            }
            return node.toString();
        }

        private static void putIds(ObjectNode node, String key, List<Long> ids) {
            if (!ids.isEmpty()) {
                node.set(key, JSON.valueToTree(ids));
            }
        }
    }

    /** Up to how many of a record's own answers a press may send. */
    public static final int MAX_SENT_FIELDS = 60;

    /** The ticked keys of the record's own answers, cleaned and bounded. */
    public static List<String> sentFields(List<String> keys) {
        List<String> out = clean(keys);
        if (out.size() > MAX_SENT_FIELDS) {
            throw new IllegalArgumentException("حداکثر ۶۰ فیلد همراه درخواست فرستاده می‌شود.");
        }
        return out;
    }

    public static List<String> parseSentFields(String json) {
        return texts(read(json, "[]"));
    }

    // ================================================================== a value we show and the value we send

    /** The JSON type of a value the administrator types for the target: a choice's code, a mapped value. */
    public enum ValueType {
        TEXT("متن"), NUMBER("عدد (اگر عدد نبود: متن)"), BOOLEAN("true / false");

        private final String labelFa;

        ValueType(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }

        /**
         * The value as the target receives it: a {@code String}, a {@code BigDecimal} or a {@code Boolean}.
         * A value declared a number that is not one is sent as the text it is (owner's decision, 2026-12-22).
         */
        Object typed(String raw, String what) {
            String value = raw == null ? "" : raw.trim();
            return switch (this) {
                case TEXT -> value;
                case NUMBER -> {
                    java.math.BigDecimal number = plainNumber(value);
                    yield number != null ? number : value;
                }
                case BOOLEAN -> {
                    if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                        throw new IllegalArgumentException("مقدار ارسالی «" + what + "» باید true یا false باشد.");
                    }
                    yield Boolean.valueOf(value.toLowerCase(Locale.ROOT));
                }
            };
        }
    }

    /** A typed number with Persian or Latin digits and «٫» or «.», or null when it is not one. */
    static java.math.BigDecimal plainNumber(String raw) {
        String value = PersianSearchNormalizer.latinDigits(raw == null ? "" : raw.trim()).replace('٫', '.');
        return PLAIN_NUMBER.matcher(value).matches() ? new java.math.BigDecimal(value) : null;
    }

    /**
     * A number as JSON. A whole number is written as one ({@code 100}, never {@code 1E+2}): some
     * receivers read the exponent form as text or refuse it.
     */
    static JsonNode numberNode(java.math.BigDecimal value) {
        java.math.BigDecimal plain = value.signum() == 0 ? java.math.BigDecimal.ZERO : value.stripTrailingZeros();
        if (plain.scale() <= 0 && (long) plain.precision() - plain.scale() <= 18) {
            return JsonNodeFactory.instance.numberNode(plain.longValueExact());
        }
        return JsonNodeFactory.instance.numberNode(value);
    }

    /** Text that is a number as a JSON number; any other text as it is. */
    static JsonNode numberOrText(String value) {
        java.math.BigDecimal number = plainNumber(value);
        return number != null ? numberNode(number) : JsonNodeFactory.instance.textNode(value);
    }

    // ================================================================== what it asks

    public enum QuestionKind {
        SHORT_TEXT("متن کوتاه"), LONG_TEXT("متن بلند"), NUMBER("عدد"), CHOICE("انتخاب از فهرست"), DATE("تاریخ");

        private final String labelFa;

        QuestionKind(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    /** What a text question may start with. */
    public enum Prefill { NONE, NEED_DESCRIPTION }

    /**
     * One option of a «choice» question: what the person reads and what the target receives —
     * «کلاس ۱» on the page, {@code 11} in the request. Without a value of its own it sends its text.
     */
    public record Choice(String label, String value) {
        public Choice {
            label = label == null ? "" : label.trim();
            value = value == null || value.isBlank() ? label : value.trim();
        }
    }

    /** The answer to a choice question: the text the person picked and the typed value that is sent. */
    public record ChoiceAnswer(String label, Object value) {}

    /**
     * @param choices   the options, for {@code CHOICE} only
     * @param valueType the JSON type the options' values are sent as
     */
    public record Question(String key, String label, QuestionKind kind, boolean required,
                           List<Choice> choices, Prefill prefill, ValueType valueType) {

        /** A question whose options are sent as the text the person sees. */
        public Question(String key, String label, QuestionKind kind, boolean required,
                        List<String> options, Prefill prefill) {
            this(key, label, kind, required, clean(options).stream().map(o -> new Choice(o, o)).toList(), prefill, ValueType.TEXT);
        }

        public Question {
            key = key == null ? "" : key.trim();
            label = label == null ? "" : label.trim();
            if (!QUESTION_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("کلید پرسش «" + key + "» باید با حرف لاتین شروع شود و فقط حرف، رقم و _ داشته باشد (حداکثر ۴۰).");
            }
            if (label.isEmpty() || label.length() > 100) {
                throw new IllegalArgumentException("عنوان پرسش «" + key + "» لازم است و حداکثر ۱۰۰ نویسه دارد.");
            }
            if (kind == null) {
                throw new IllegalArgumentException("نوع پرسش «" + key + "» را انتخاب کنید.");
            }
            if (kind == QuestionKind.CHOICE) {
                choices = choices == null ? List.of() : List.copyOf(choices);
                valueType = valueType == null ? ValueType.TEXT : valueType;
                if (choices.isEmpty() || choices.size() > MAX_CHOICES) {
                    throw new IllegalArgumentException("پرسش انتخابی «" + label + "» بین ۱ تا ۲۰ گزینه دارد.");
                }
                Set<String> labels = new HashSet<>();
                for (Choice choice : choices) {
                    if (choice.label().isEmpty()) {
                        throw new IllegalArgumentException("یکی از گزینه‌های «" + label + "» متن نمایشی ندارد.");
                    }
                    if (choice.label().length() > MAX_CHOICE_TEXT || choice.value().length() > MAX_CHOICE_TEXT) {
                        throw new IllegalArgumentException("هر گزینهٔ «" + label + "» حداکثر ۱۰۰ نویسه است.");
                    }
                    // The page posts the text back, so two options may share a value but never a text.
                    if (!labels.add(choice.label())) {
                        throw new IllegalArgumentException("گزینهٔ «" + choice.label() + "» در «" + label + "» تکراری است.");
                    }
                    valueType.typed(choice.value(), label + " ← " + choice.label());
                }
            } else {
                choices = List.of();
                valueType = ValueType.TEXT;
            }
            prefill = prefill == null ? Prefill.NONE : prefill;
            if (prefill != Prefill.NONE && kind != QuestionKind.SHORT_TEXT && kind != QuestionKind.LONG_TEXT) {
                prefill = Prefill.NONE;
            }
        }

        public int maxLength() {
            return kind == QuestionKind.LONG_TEXT ? MAX_LONG_TEXT : MAX_SHORT_TEXT;
        }

        /** What picking the option with this text answers, or null when there is no such option. */
        public ChoiceAnswer answerFor(String choiceLabel) {
            return choices.stream().filter(c -> c.label().equals(choiceLabel)).findFirst()
                    .map(c -> new ChoiceAnswer(c.label(), valueType.typed(c.value(), label))).orElse(null);
        }
    }

    public static List<Question> parseQuestions(String json) {
        JsonNode node = read(json, "[]");
        List<Question> out = new ArrayList<>();
        for (JsonNode q : node) {
            out.add(new Question(text(q.get("key")), text(q.get("label")), questionKind(text(q.get("kind"))),
                    q.path("required").asBoolean(false), choices(q.get("options")), prefill(text(q.get("prefill"))),
                    enumOf(ValueType.class, text(q.get("valueType")))));
        }
        return validateQuestions(out);
    }

    public static List<Question> validateQuestions(List<Question> questions) {
        if (questions.size() > MAX_QUESTIONS) {
            throw new IllegalArgumentException("یک دکمه حداکثر ۵ پرسش دارد.");
        }
        Set<String> keys = new HashSet<>();
        for (Question q : questions) {
            if (!keys.add(q.key().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("کلید پرسش «" + q.key() + "» تکراری است.");
            }
        }
        return List.copyOf(questions);
    }

    public static String questionsToJson(List<Question> questions) {
        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        for (Question q : questions) {
            ObjectNode node = array.addObject();
            node.put("key", q.key());
            node.put("label", q.label());
            node.put("kind", q.kind().name());
            node.put("required", q.required());
            ArrayNode options = node.putArray("options");
            for (Choice choice : q.choices()) {
                // An option that sends its own text stays the plain string it always was.
                if (choice.value().equals(choice.label())) {
                    options.add(choice.label());
                } else {
                    options.addObject().put("label", choice.label()).put("value", choice.value());
                }
            }
            node.put("prefill", q.prefill().name());
            if (q.valueType() != ValueType.TEXT) {
                node.put("valueType", q.valueType().name());
            }
        }
        return array.toString();
    }

    /** Options as stored: a plain string (its value is its text) or {@code {label, value}}. */
    static List<Choice> choices(JsonNode node) {
        List<Choice> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(n -> out.add(n.isObject() ? new Choice(text(n.get("label")), text(n.get("value")))
                    : new Choice(n.asText(), null)));
        }
        return out;
    }

    public static QuestionKind questionKind(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return QuestionKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("نوع پرسش «" + raw + "» شناخته نیست.");
        }
    }

    static Prefill prefill(String raw) {
        if (raw == null || raw.isBlank()) {
            return Prefill.NONE;
        }
        try {
            return Prefill.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Prefill.NONE;
        }
    }

    // ================================================================== what it sends (MAPPED)

    /** How a time is written. */
    public enum TimeFormat {
        ISO_UTC("ISO-8601 (UTC)"), EPOCH_MS("میلی‌ثانیه از ۱۹۷۰"), DATE("yyyy-MM-dd (ساعت کارخانه)"),
        DATE_TIME("yyyy-MM-dd HH:mm (ساعت کارخانه)"), JALALI_DATE("تاریخ شمسی 1405/09/22");

        private final String labelFa;

        TimeFormat(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    /** What an empty value does to its key. */
    public enum WhenEmpty {
        OMIT("کلید فرستاده نشود"), NULL("null فرستاده شود"), EMPTY_STRING("رشتهٔ خالی فرستاده شود");

        private final String labelFa;

        WhenEmpty(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    /**
     * The JSON type a field's value is written as: its own, or converted. {@code NUMBER} turns text
     * that is a number into one; text that is not is sent as it is, never refused.
     */
    public enum SendAs {
        AS_IS("نوع خودش"), TEXT("متن — \"42\""), NUMBER("عدد — 42 (اگر عدد نبود: متن)");

        private final String labelFa;

        SendAs(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    /** The type a constant is written as. */
    public enum ConstantType { TEXT, NUMBER, BOOLEAN, NULL }

    /** Which units' supervisors a row sends (§66.10.3). */
    public enum SupervisorUnits {
        OWN("فقط واحد نیاز"), OWN_AND_ANCESTORS("واحد نیاز و واحدهای بالادست"), NEAREST_WITH_ANY("نزدیک‌ترین واحدی که سرپرست دارد");

        private final String labelFa;

        SupervisorUnits(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    public enum SupervisorCount { ALL, FIRST }

    public enum SupervisorAs { CODES, OBJECTS }

    public record SupervisorOptions(SupervisorUnits units, SupervisorCount count, SupervisorAs as) {
        public SupervisorOptions {
            units = units == null ? SupervisorUnits.OWN : units;
            count = count == null ? SupervisorCount.ALL : count;
            as = as == null ? SupervisorAs.CODES : as;
        }

        public static SupervisorOptions defaults() {
            return new SupervisorOptions(null, null, null);
        }
    }

    /** «Our value → the target's value», e.g. {@code HIGH → 1}. */
    public record MappedValue(String from, String to) {
        public MappedValue {
            from = from == null ? "" : from.trim();
            to = to == null ? "" : to.trim();
        }
    }

    /**
     * Translates a text field's value into the target's own code on the way out — a priority, a need
     * type, a unit — so the target need not know our codes.
     *
     * @param keepOthers a value not listed is sent as it is; otherwise it counts as empty, and the
     *                   row's «when empty» decides (a required row then refuses the press)
     */
    public record ValueMap(List<MappedValue> values, ValueType type, boolean keepOthers) {
        public ValueMap {
            values = values == null ? List.of() : List.copyOf(values);
            type = type == null ? ValueType.TEXT : type;
            if (values.size() > MAX_MAPPED_VALUES) {
                throw new IllegalArgumentException("تبدیل مقدار حداکثر ۵۰ ردیف دارد.");
            }
            Set<String> seen = new HashSet<>();
            for (MappedValue value : values) {
                if (value.from().isEmpty() || value.to().isEmpty()) {
                    throw new IllegalArgumentException("در تبدیل مقدار، هر دو طرف هر ردیف لازم است («مقدار ما» و «مقدار ارسالی»).");
                }
                if (value.from().length() > MAX_SHORT_TEXT || value.to().length() > MAX_SHORT_TEXT) {
                    throw new IllegalArgumentException("هر مقدار در تبدیل مقدار حداکثر ۲۰۰ نویسه است.");
                }
                if (!seen.add(value.from())) {
                    throw new IllegalArgumentException("در تبدیل مقدار، «" + value.from() + "» دو بار آمده است.");
                }
                type.typed(value.to(), value.from());
            }
        }

        /** The target's value for ours, or null when it is not listed. */
        Object translate(String value) {
            return values.stream().filter(v -> v.from().equals(value.trim())).findFirst()
                    .map(v -> type.typed(v.to(), v.from())).orElse(null);
        }
    }

    /**
     * One row of a mapped body: a key path in the target's JSON and its value — a catalogue field,
     * or a constant. Exactly one of {@code field} and {@code constantType} is set.
     */
    public record BodyRow(String path, String field, ConstantType constantType, String constant,
                          TimeFormat timeFormat, SendAs sendAs, WhenEmpty whenEmpty, boolean required,
                          SupervisorOptions supervisors, ValueMap valueMap) {

        public BodyRow(String path, String field, ConstantType constantType, String constant,
                       TimeFormat timeFormat, SendAs sendAs, WhenEmpty whenEmpty, boolean required,
                       SupervisorOptions supervisors) {
            this(path, field, constantType, constant, timeFormat, sendAs, whenEmpty, required, supervisors, null);
        }

        public BodyRow {
            path = path == null ? "" : path.trim();
            field = field == null || field.isBlank() ? null : field.trim();
            whenEmpty = whenEmpty == null ? WhenEmpty.OMIT : whenEmpty;
            sendAs = sendAs == null ? SendAs.AS_IS : sendAs;
            List<String> segments = List.of(path.split("\\.", -1));
            if (path.isEmpty() || segments.size() > MAX_PATH_DEPTH
                    || segments.stream().anyMatch(s -> !KEY_SEGMENT.matcher(s).matches())) {
                throw new IllegalArgumentException("مسیر کلید «" + path + "» نامعتبر است: نام‌هایی با حرف لاتین، رقم، _ یا - "
                        + "(هر کدام حداکثر ۶۴ نویسه) که با نقطه جدا شده‌اند، حداکثر ۴ سطح.");
            }
            if ((field == null) == (constantType == null)) {
                throw new IllegalArgumentException("برای «" + path + "» یا یک فیلد انتخاب کنید یا یک مقدار ثابت.");
            }
            if (field != null) {
                if (!OutboundCatalogue.isKnown(field)) {
                    throw new IllegalArgumentException("فیلد «" + field + "» در فهرست فیلدهای قابل ارسال نیست.");
                }
                constant = null;
                if (OutboundCatalogue.FIRST_SUPERVISOR.equals(field)) {
                    // One code, whatever the row's «تعداد» and «شکل» columns say; only the units are chosen.
                    supervisors = new SupervisorOptions(supervisors == null ? SupervisorUnits.OWN : supervisors.units(),
                            SupervisorCount.FIRST, SupervisorAs.CODES);
                } else if (OutboundCatalogue.typeOf(field) == OutboundCatalogue.ValueType.SUPERVISORS) {
                    supervisors = supervisors == null ? SupervisorOptions.defaults() : supervisors;
                } else {
                    supervisors = null;
                }
                OutboundCatalogue.ValueType type = OutboundCatalogue.typeOf(field);
                if (type == OutboundCatalogue.ValueType.TIME) {
                    timeFormat = timeFormat == null ? TimeFormat.ISO_UTC : timeFormat;
                } else if (type != OutboundCatalogue.ValueType.ANSWER && type != OutboundCatalogue.ValueType.FIELD) {
                    // An answer keeps its format: it applies only when the question is a date.
                    timeFormat = null;
                }
                // A control the form hides still posts its value; what the field cannot use is dropped here.
                boolean converts = switch (type) {
                    case ANSWER, FIELD -> true;
                    case NUMBER -> sendAs == SendAs.TEXT;
                    case TEXT -> sendAs == SendAs.NUMBER;
                    case SUPERVISORS -> sendAs == SendAs.NUMBER && supervisors.as() == SupervisorAs.CODES;
                    default -> false;
                };
                if (!converts) {
                    sendAs = SendAs.AS_IS;
                }
                if (!type.mayBeTranslated() || (valueMap != null && valueMap.values().isEmpty())) {
                    valueMap = null;
                }
            } else {
                supervisors = null;
                valueMap = null;
                timeFormat = null;
                sendAs = SendAs.AS_IS;
                required = false;
                constant = constant == null ? "" : constant.trim();
                switch (constantType) {
                    case TEXT -> {
                        if (constant.length() > MAX_CONSTANT_TEXT) {
                            throw new IllegalArgumentException("مقدار ثابت «" + path + "» حداکثر ۵۰۰ نویسه است.");
                        }
                    }
                    case NUMBER -> {
                        // Not a number is sent as text; nothing at all is a forgotten value.
                        if (constant.isEmpty()) {
                            throw new IllegalArgumentException("مقدار ثابت «" + path + "» را بنویسید.");
                        }
                        if (constant.length() > MAX_CONSTANT_TEXT) {
                            throw new IllegalArgumentException("مقدار ثابت «" + path + "» حداکثر ۵۰۰ نویسه است.");
                        }
                    }
                    case BOOLEAN -> {
                        String lower = constant.toLowerCase(Locale.ROOT);
                        if (!lower.equals("true") && !lower.equals("false")) {
                            throw new IllegalArgumentException("مقدار ثابت «" + path + "» باید true یا false باشد.");
                        }
                        constant = lower;
                    }
                    case NULL -> constant = "";
                }
            }
        }

        /** The value of a constant row as the JSON type it was declared with. */
        public JsonNode constantNode() {
            return switch (constantType) {
                case TEXT -> JsonNodeFactory.instance.textNode(constant);
                case NUMBER -> numberOrText(constant);
                case BOOLEAN -> JsonNodeFactory.instance.booleanNode(Boolean.parseBoolean(constant));
                case NULL -> JsonNodeFactory.instance.nullNode();
            };
        }

        public List<String> segments() {
            return List.of(path.split("\\."));
        }
    }

    /**
     * A mapped body: its rows, and optionally a key under which the whole standard envelope travels
     * too («با پیوست استاندارد»), for a target that stores what it is sent.
     */
    public record BodyMapping(List<BodyRow> rows, String standardAt) {

        public BodyMapping {
            rows = rows == null ? List.of() : List.copyOf(rows);
            standardAt = standardAt == null || standardAt.isBlank() ? null : standardAt.trim();
            if (rows.isEmpty() && standardAt == null) {
                throw new IllegalArgumentException("برای «کلیدهای دلخواه» دست‌کم یک کلید اضافه کنید.");
            }
            if (rows.size() > MAX_ROWS) {
                throw new IllegalArgumentException("«کلیدهای دلخواه» حداکثر ۶۰ کلید دارد.");
            }
            List<String> paths = new ArrayList<>();
            for (BodyRow row : rows) {
                paths.add(row.path());
            }
            if (standardAt != null) {
                if (!KEY_SEGMENT.matcher(standardAt).matches()) {
                    throw new IllegalArgumentException("کلید پیوست استاندارد «" + standardAt + "» نامعتبر است.");
                }
                paths.add(standardAt);
            }
            requireDistinctPaths(paths);
        }

        public static BodyMapping parse(String json) {
            JsonNode node = read(json, "{}");
            List<BodyRow> rows = new ArrayList<>();
            for (JsonNode row : node.path("rows")) {
                JsonNode sup = row.get("supervisors");
                rows.add(new BodyRow(text(row.get("path")), text(row.get("field")),
                        enumOf(ConstantType.class, text(row.get("constantType"))), text(row.get("constant")),
                        enumOf(TimeFormat.class, text(row.get("timeFormat"))), sendAs(row),
                        enumOf(WhenEmpty.class, text(row.get("whenEmpty"))), row.path("required").asBoolean(false),
                        sup == null || sup.isNull() ? null : new SupervisorOptions(
                                enumOf(SupervisorUnits.class, text(sup.get("units"))),
                                enumOf(SupervisorCount.class, text(sup.get("count"))),
                                enumOf(SupervisorAs.class, text(sup.get("as")))), valueMap(row.get("valueMap"))));
            }
            return new BodyMapping(rows, text(node.get("standardAt")));
        }

        /** Stored as one flag or none, so a mapping saved before 2026-12-22 reads and writes the same. */
        private static SendAs sendAs(JsonNode row) {
            return row.path("numberAsText").asBoolean(false) ? SendAs.TEXT
                    : row.path("textAsNumber").asBoolean(false) ? SendAs.NUMBER : SendAs.AS_IS;
        }

        private static ValueMap valueMap(JsonNode node) {
            if (node == null || !node.isObject()) {
                return null;
            }
            List<MappedValue> values = new ArrayList<>();
            node.path("values").forEach(v -> values.add(new MappedValue(text(v.get("from")), text(v.get("to")))));
            return new ValueMap(values, enumOf(ValueType.class, text(node.get("type"))), node.path("keepOthers").asBoolean(false));
        }

        public String toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            ArrayNode array = node.putArray("rows");
            for (BodyRow row : rows) {
                ObjectNode r = array.addObject();
                r.put("path", row.path());
                if (row.field() != null) {
                    r.put("field", row.field());
                } else {
                    r.put("constantType", row.constantType().name());
                    r.put("constant", row.constant());
                }
                if (row.timeFormat() != null) {
                    r.put("timeFormat", row.timeFormat().name());
                }
                if (row.sendAs() != SendAs.AS_IS) {
                    r.put(row.sendAs() == SendAs.TEXT ? "numberAsText" : "textAsNumber", true);
                }
                r.put("whenEmpty", row.whenEmpty().name());
                r.put("required", row.required());
                if (row.supervisors() != null) {
                    ObjectNode s = r.putObject("supervisors");
                    s.put("units", row.supervisors().units().name());
                    s.put("count", row.supervisors().count().name());
                    s.put("as", row.supervisors().as().name());
                }
                if (row.valueMap() != null) {
                    ObjectNode m = r.putObject("valueMap");
                    m.put("type", row.valueMap().type().name());
                    m.put("keepOthers", row.valueMap().keepOthers());
                    ArrayNode values = m.putArray("values");
                    row.valueMap().values().forEach(v -> values.addObject().put("from", v.from()).put("to", v.to()));
                }
            }
            if (standardAt != null) {
                node.put("standardAt", standardAt);
            }
            return node.toString();
        }
    }

    /**
     * Two rows may not write one path, nor a path and one of its prefixes ({@code WorkOrder} and
     * {@code WorkOrder.Class}): the second would silently replace or be replaced by the first.
     */
    static void requireDistinctPaths(List<String> paths) {
        Set<String> seen = new HashSet<>();
        for (String path : paths) {
            if (!seen.add(path)) {
                throw new IllegalArgumentException("مسیر «" + path + "» دو بار آمده است.");
            }
        }
        for (String a : paths) {
            for (String b : paths) {
                if (!a.equals(b) && b.startsWith(a + ".")) {
                    throw new IllegalArgumentException("مسیر «" + a + "» پیشوند «" + b + "» است؛ یکی از آن دو را بردارید.");
                }
            }
        }
    }

    // ================================================================== what comes back

    /**
     * Where the target's answer carries the number, the link and the message, and what «success»
     * looks like. Pointers are RFC 6901; a pointer that finds nothing is not an error — the request
     * is then {@code SENT} without a number.
     */
    public record AnswerMapping(String externalIdPointer, String urlPointer, String messagePointer,
                                String successPointer, String successEquals, String externalIdHeader) {

        public static final String LOCATION = "Location";

        /**
         * Answer headers that carry a credential or a session of the other system. The number read
         * from the chosen header is shown on the need's page and goes into the Excel file, so with
         * one of these the button would publish a secret (issue R-49).
         */
        private static final Set<String> SECRET_HEADERS = Set.of("set-cookie", "set-cookie2", "cookie",
                "authorization", "proxy-authorization", "www-authenticate", "proxy-authenticate",
                "authentication-info", "proxy-authentication-info");

        private static boolean isSecretHeader(String name) {
            return name != null && SECRET_HEADERS.contains(name.trim().toLowerCase(Locale.ROOT));
        }

        public AnswerMapping {
            externalIdPointer = pointer(externalIdPointer, "/externalId", "شمارهٔ خارجی");
            urlPointer = pointer(urlPointer, "/url", "پیوند");
            messagePointer = pointer(messagePointer, "/message", "پیام");
            successPointer = successPointer == null || successPointer.isBlank() ? null
                    : pointer(successPointer, null, "شرط موفقیت");
            successEquals = successEquals == null ? null : successEquals.trim();
            if (successPointer != null) {
                if (successEquals == null || successEquals.isEmpty()) {
                    throw new IllegalArgumentException("برای شرط موفقیت، مقدار مورد انتظار را بنویسید (مثلاً true).");
                }
                try {
                    JSON.readTree(successEquals);
                } catch (JsonProcessingException e) {
                    throw new IllegalArgumentException("مقدار شرط موفقیت باید یک مقدار JSON باشد: true، 1 یا \"OK\".");
                }
            } else {
                successEquals = null;
            }
            externalIdHeader = externalIdHeader == null || externalIdHeader.isBlank() ? null : externalIdHeader.trim();
            if (externalIdHeader != null && !OutboundCredentialPolicy.HEADER_NAME.matcher(externalIdHeader).matches()) {
                throw new IllegalArgumentException("نام هدر شمارهٔ خارجی نامعتبر است.");
            }
            if (isSecretHeader(externalIdHeader)) {
                throw new IllegalArgumentException("هدر «" + externalIdHeader
                        + "» اطلاعات ورود سامانهٔ مقصد را دارد و نمی‌تواند شمارهٔ درخواست باشد.");
            }
        }

        public static AnswerMapping defaults() {
            return new AnswerMapping(null, null, null, null, null, null);
        }

        public JsonNode successExpected() {
            try {
                return successEquals == null ? null : JSON.readTree(successEquals);
            } catch (JsonProcessingException e) {
                return null;
            }
        }

        public static AnswerMapping parse(String json) {
            if (json == null || json.isBlank()) {
                return defaults();
            }
            JsonNode node = read(json, "{}");
            // Saved before such a header was refused: the request is still delivered and its answer
            // read, without that header.
            String header = text(node.get("externalIdHeader"));
            return new AnswerMapping(text(node.get("externalId")), text(node.get("url")), text(node.get("message")),
                    text(node.get("successPointer")), text(node.get("successEquals")), isSecretHeader(header) ? null : header);
        }

        public String toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            node.put("externalId", externalIdPointer);
            node.put("url", urlPointer);
            node.put("message", messagePointer);
            if (successPointer != null) {
                node.put("successPointer", successPointer);
                node.put("successEquals", successEquals);
            }
            if (externalIdHeader != null) {
                node.put("externalIdHeader", externalIdHeader);
            }
            return node.toString();
        }

        private static String pointer(String raw, String fallback, String what) {
            String value = raw == null || raw.isBlank() ? fallback : raw.trim();
            if (value == null) {
                return null;
            }
            if (!value.startsWith("/") || value.length() > 200) {
                throw new IllegalArgumentException("اشاره‌گر «" + what + "» باید با / شروع شود (JSON Pointer)، مثل /result/woNumber.");
            }
            try {
                JsonPointer.compile(value);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("اشاره‌گر «" + what + "» نامعتبر است.");
            }
            return value;
        }
    }

    // ================================================================== helpers

    static JsonNode read(String json, String empty) {
        try {
            return JSON.readTree(json == null || json.isBlank() ? empty : json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored outbound action JSON is not valid", e);
        }
    }

    static String text(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    static List<String> texts(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(n -> out.add(n.asText()));
        }
        return out;
    }

    static List<Long> longs(JsonNode node) {
        List<Long> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(n -> out.add(n.asLong()));
        }
        return out;
    }

    static List<String> clean(List<String> values) {
        if (values == null) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                out.add(value.trim());
            }
        }
        return List.copyOf(out);
    }

    public static <E extends Enum<E>> E enumOf(Class<E> type, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("مقدار «" + raw + "» برای این تنظیم شناخته نیست.");
        }
    }
}
