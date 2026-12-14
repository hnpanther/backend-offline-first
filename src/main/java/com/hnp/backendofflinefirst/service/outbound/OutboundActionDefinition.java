package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
    public static final int MAX_SHORT_TEXT = 200;
    public static final int MAX_LONG_TEXT = 2000;
    static final Pattern KEY_SEGMENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]{0,63}");
    static final Pattern QUESTION_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,39}");

    private OutboundActionDefinition() {
    }

    // ================================================================== who sees the button

    /**
     * Optional narrowing of where a button is offered. An empty list means «any». A closed need
     * never offers an action, whatever is ticked.
     */
    public record Filters(List<String> needTypes, List<Long> unitIds, List<String> priorities, List<String> states) {

        public Filters {
            needTypes = clean(needTypes);
            unitIds = unitIds == null ? List.of() : unitIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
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

        public static Filters none() {
            return new Filters(List.of(), List.of(), List.of(), List.of());
        }

        public boolean matches(AssetMaintenanceNeed need) {
            if (need == null || need.getState() == null || !need.getState().isLive()) {
                return false;
            }
            return (needTypes.isEmpty() || needTypes.contains(need.getNeedTypeCode()))
                    && (unitIds.isEmpty() || unitIds.contains(need.getOperationalUnitId()))
                    && (priorities.isEmpty() || (need.getPriority() != null && priorities.contains(need.getPriority().name())))
                    && (states.isEmpty() || states.contains(need.getState().name()));
        }

        public static Filters parse(String json) {
            JsonNode node = read(json, "{}");
            return new Filters(texts(node.get("needTypes")), longs(node.get("unitIds")),
                    texts(node.get("priorities")), texts(node.get("states")));
        }

        public String toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            node.set("needTypes", JSON.valueToTree(needTypes));
            node.set("unitIds", JSON.valueToTree(unitIds));
            node.set("priorities", JSON.valueToTree(priorities));
            node.set("states", JSON.valueToTree(states));
            return node.toString();
        }
    }

    // ================================================================== what it asks

    public enum QuestionKind {
        SHORT_TEXT("متن کوتاه"), LONG_TEXT("متن بلند"), CHOICE("انتخاب از فهرست"), DATE("تاریخ");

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

    public record Question(String key, String label, QuestionKind kind, boolean required,
                           List<String> options, Prefill prefill) {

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
            options = clean(options);
            if (kind == QuestionKind.CHOICE) {
                if (options.isEmpty() || options.size() > MAX_CHOICES) {
                    throw new IllegalArgumentException("پرسش انتخابی «" + label + "» بین ۱ تا ۲۰ گزینه دارد.");
                }
                if (options.stream().anyMatch(o -> o.length() > 100)) {
                    throw new IllegalArgumentException("هر گزینهٔ «" + label + "» حداکثر ۱۰۰ نویسه است.");
                }
            } else {
                options = List.of();
            }
            prefill = prefill == null ? Prefill.NONE : prefill;
            if (prefill != Prefill.NONE && kind != QuestionKind.SHORT_TEXT && kind != QuestionKind.LONG_TEXT) {
                prefill = Prefill.NONE;
            }
        }

        public int maxLength() {
            return kind == QuestionKind.LONG_TEXT ? MAX_LONG_TEXT : MAX_SHORT_TEXT;
        }
    }

    public static List<Question> parseQuestions(String json) {
        JsonNode node = read(json, "[]");
        List<Question> out = new ArrayList<>();
        for (JsonNode q : node) {
            out.add(new Question(text(q.get("key")), text(q.get("label")), questionKind(text(q.get("kind"))),
                    q.path("required").asBoolean(false), texts(q.get("options")), prefill(text(q.get("prefill")))));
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
            node.set("options", JSON.valueToTree(q.options()));
            node.put("prefill", q.prefill().name());
        }
        return array.toString();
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

    /**
     * One row of a mapped body: a key path in the target's JSON and its value — a catalogue field,
     * or a constant. Exactly one of {@code field} and {@code constantType} is set.
     */
    public record BodyRow(String path, String field, ConstantType constantType, String constant,
                          TimeFormat timeFormat, boolean numberAsText, WhenEmpty whenEmpty, boolean required,
                          SupervisorOptions supervisors) {

        public BodyRow {
            path = path == null ? "" : path.trim();
            field = field == null || field.isBlank() ? null : field.trim();
            whenEmpty = whenEmpty == null ? WhenEmpty.OMIT : whenEmpty;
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
                } else if (type != OutboundCatalogue.ValueType.ANSWER) {
                    // An answer keeps its format: it applies only when the question is a date.
                    timeFormat = null;
                }
            } else {
                supervisors = null;
                timeFormat = null;
                numberAsText = false;
                required = false;
                constant = constant == null ? "" : constant.trim();
                switch (constantType) {
                    case TEXT -> {
                        if (constant.length() > MAX_CONSTANT_TEXT) {
                            throw new IllegalArgumentException("مقدار ثابت «" + path + "» حداکثر ۵۰۰ نویسه است.");
                        }
                    }
                    case NUMBER -> {
                        try {
                            new java.math.BigDecimal(constant);
                        } catch (NumberFormatException e) {
                            throw new IllegalArgumentException("مقدار ثابت «" + path + "» عدد نیست.");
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
                case NUMBER -> JsonNodeFactory.instance.numberNode(new java.math.BigDecimal(constant));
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
                throw new IllegalArgumentException("بدنهٔ نگاشت‌شده دست‌کم یک ردیف لازم دارد.");
            }
            if (rows.size() > MAX_ROWS) {
                throw new IllegalArgumentException("بدنهٔ نگاشت‌شده حداکثر ۶۰ ردیف دارد.");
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
                        enumOf(TimeFormat.class, text(row.get("timeFormat"))), row.path("numberAsText").asBoolean(false),
                        enumOf(WhenEmpty.class, text(row.get("whenEmpty"))), row.path("required").asBoolean(false),
                        sup == null || sup.isNull() ? null : new SupervisorOptions(
                                enumOf(SupervisorUnits.class, text(sup.get("units"))),
                                enumOf(SupervisorCount.class, text(sup.get("count"))),
                                enumOf(SupervisorAs.class, text(sup.get("as"))))));
            }
            return new BodyMapping(rows, text(node.get("standardAt")));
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
                if (row.numberAsText()) {
                    r.put("numberAsText", true);
                }
                r.put("whenEmpty", row.whenEmpty().name());
                r.put("required", row.required());
                if (row.supervisors() != null) {
                    ObjectNode s = r.putObject("supervisors");
                    s.put("units", row.supervisors().units().name());
                    s.put("count", row.supervisors().count().name());
                    s.put("as", row.supervisors().as().name());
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
            return new AnswerMapping(text(node.get("externalId")), text(node.get("url")), text(node.get("message")),
                    text(node.get("successPointer")), text(node.get("successEquals")), text(node.get("externalIdHeader")));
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
