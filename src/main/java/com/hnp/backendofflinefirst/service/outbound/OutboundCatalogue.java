package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.OutboundSubjectType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The closed list of facts a mapped body may send (V71, roadmap §66.10.2), each with the Persian
 * label the panel's picker shows. The panel never offers a column name or a path into our data; a
 * new entry here is a contract change, reviewed like one.
 *
 * <p>Every key is filled by {@link OutboundFacts} at the press; a fact the need does not have
 * (a form need has no alarm parameter) is simply empty, and the row's «when empty» decides.
 */
public final class OutboundCatalogue {

    public enum ValueType {
        TEXT, NUMBER, TIME, SUPERVISORS,
        /** {@code answers.<key>}: what the person was asked at the press. */
        ANSWER,
        /** {@code fields.<key>}: one of the record's own answers, with the type its field has. */
        FIELD;

        /** Whether a row may turn one of our values into the target's («تبدیل مقدار»). */
        public boolean mayBeTranslated() {
            return this == TEXT || this == FIELD;
        }
    }

    /** {@code personal}: a person's name leaving the plant — flagged on the row and in the docs. */
    public record Entry(String key, String labelFa, ValueType type, boolean personal) {}

    /**
     * The personnel code of one supervisor, the first (2026-12-14): the unit's «سرپرست اصلی», or the
     * lowest code when none is marked — a single text value, not a list. It is {@code unit.supervisors}
     * with «the first» and «personnel code» fixed ({@link OutboundActionDefinition.BodyRow} pins them),
     * so a row needs only its units; offered because those two choices were easy to miss.
     */
    public static final String FIRST_SUPERVISOR = "unit.supervisors.first";

    /**
     * Suffix of a choice answer's text: {@code answers.cls} is the code that is sent,
     * {@code answers.cls.label} what the person read.
     */
    static final String ANSWER_LABEL = ".label";

    private static final Pattern ANSWER_KEY = Pattern.compile("answers\\.[A-Za-z][A-Za-z0-9_]{0,39}(\\.label)?");

    /** {@code fields.<key>} is the value; {@code fields.<key>.text} what a person reads (a label, a Jalali date). */
    public static final String FIELD_PREFIX = "fields.";
    public static final String FIELD_TEXT = ".text";
    private static final Pattern FIELD_KEY = Pattern.compile("fields\\.[A-Za-z0-9_-]{1,100}(\\.text)?");

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();

    static {
        add("need.id", "شناسهٔ نیاز", ValueType.NUMBER);
        add("need.description", "شرح نیاز", ValueType.TEXT);
        add("need.type.code", "کد نوع نیاز", ValueType.TEXT);
        add("need.type.label", "عنوان نوع نیاز", ValueType.TEXT);
        add("need.priority", "اولویت نیاز (LOW / MEDIUM / HIGH)", ValueType.TEXT);
        add("need.priority.label", "اولویت نیاز (فارسی)", ValueType.TEXT);
        add("need.state", "وضعیت نیاز (OPEN / IN_PROGRESS)", ValueType.TEXT);
        add("need.state.label", "وضعیت نیاز (فارسی)", ValueType.TEXT);
        add("need.raisedAt", "زمان ثبت نیاز", ValueType.TIME);
        add("need.startedAt", "زمان شروع کار نیاز", ValueType.TIME);
        add("need.raisedBy.personnelCode", "کد پرسنلی ثبت‌کنندهٔ نیاز", ValueType.TEXT);
        add("need.raisedBy.username", "نام کاربری ثبت‌کنندهٔ نیاز", ValueType.TEXT);
        add("unit.code", "کد واحد عملیاتی", ValueType.TEXT);
        add("unit.name", "نام واحد عملیاتی", ValueType.TEXT);
        add("unit.parent.code", "کد واحد بالادست", ValueType.TEXT);
        add("unit.parent.name", "نام واحد بالادست", ValueType.TEXT);
        add("unit.supervisors", "سرپرستان واحد (کد پرسنلی)", ValueType.SUPERVISORS);
        add(FIRST_SUPERVISOR, "کد پرسنلی نخستین سرپرست واحد (سرپرست اصلی، وگرنه کوچک‌ترین کد)", ValueType.SUPERVISORS);
        add("asset.id", "شناسهٔ تجهیز", ValueType.NUMBER);
        add("asset.code", "کد تجهیز", ValueType.TEXT);
        add("asset.name", "نام تجهیز", ValueType.TEXT);
        add("asset.nameFa", "نام فارسی تجهیز", ValueType.TEXT);
        add("asset.description", "شرح تجهیز", ValueType.TEXT);
        add("asset.criticality", "بحرانیت تجهیز", ValueType.TEXT);
        add("asset.class.name", "کلاس تجهیز", ValueType.TEXT);
        add("asset.subFunction.code", "کد ساب‌فانکشن", ValueType.TEXT);
        add("asset.subFunction.tag", "تگ ساب‌فانکشن", ValueType.TEXT);
        add("asset.subFunction.name", "نام ساب‌فانکشن", ValueType.TEXT);
        add("asset.subFunction.nameFa", "نام فارسی ساب‌فانکشن", ValueType.TEXT);
        add("asset.mainFunction.code", "کد مین‌فانکشن", ValueType.TEXT);
        add("asset.mainFunction.name", "نام مین‌فانکشن", ValueType.TEXT);
        add("asset.mainFunction.nameFa", "نام فارسی مین‌فانکشن", ValueType.TEXT);
        add("asset.system.code", "کد سیستم", ValueType.TEXT);
        add("asset.system.name", "نام سیستم", ValueType.TEXT);
        add("asset.system.nameFa", "نام فارسی سیستم", ValueType.TEXT);
        add("asset.location.code", "کد لوکیشن", ValueType.TEXT);
        add("asset.location.name", "نام لوکیشن", ValueType.TEXT);
        add("asset.location.nameFa", "نام فارسی لوکیشن", ValueType.TEXT);
        add("source.kind", "منبع نیاز (ALARM / FORM)", ValueType.TEXT);
        add("source.alarm.id", "شمارهٔ آلارم", ValueType.NUMBER);
        add("source.alarm.raisedAt", "زمان بروز آلارم", ValueType.TIME);
        add("source.alarm.priority", "اولویت آلارم (LOW / MEDIUM / HIGH)", ValueType.TEXT);
        add("source.alarm.occurrences", "تعداد تکرار آلارم", ValueType.NUMBER);
        add("source.logSheet.id", "شمارهٔ لاگ‌شیت آلارم", ValueType.NUMBER);
        add("source.parameter.key", "کلید پارامتر آلارم", ValueType.TEXT);
        add("source.parameter.label", "عنوان پارامتر آلارم", ValueType.TEXT);
        add("source.value", "آخرین مقدار پارامتر", ValueType.NUMBER);
        add("source.value.time", "زمان آخرین مقدار", ValueType.TIME);
        add("source.unit", "واحد اندازه‌گیری پارامتر", ValueType.TEXT);
        add("source.severity", "شدت آلارم", ValueType.TEXT);
        add("source.expectedAction", "اقدام مورد انتظار قاعدهٔ آلارم", ValueType.TEXT);
        add("source.form.code", "کد فرم مبدأ", ValueType.TEXT);
        add("source.form.title", "عنوان فرم مبدأ", ValueType.TEXT);
        add("source.filing.id", "شناسهٔ فرم ثبت‌شده", ValueType.NUMBER);
        add("source.filing.number", "شمارهٔ استعلام فرم (مجوز)", ValueType.TEXT);
        add("source.filing.submittedAt", "زمان ثبت نهایی فرم", ValueType.TIME);
        add("source.filing.reportedBy.personnelCode", "کد پرسنلی ثبت‌کنندهٔ فرم", ValueType.TEXT);
        add("form.code", "کد فرم", ValueType.TEXT);
        add("form.title", "عنوان فرم", ValueType.TEXT);
        add("filing.id", "شناسهٔ فرم ثبت‌شده", ValueType.NUMBER);
        add("filing.number", "شمارهٔ استعلام فرم (مجوز)", ValueType.TEXT);
        add("filing.status", "وضعیت فرم (SUBMITTED / APPROVED)", ValueType.TEXT);
        add("filing.submittedAt", "زمان ثبت نهایی فرم", ValueType.TIME);
        add("filing.approvedAt", "زمان تأیید فرم", ValueType.TIME);
        add("filing.reportedBy.personnelCode", "کد پرسنلی ثبت‌کنندهٔ فرم", ValueType.TEXT);
        add("round.id", "شناسهٔ لاگ شیت", ValueType.NUMBER);
        add("round.title", "عنوان لاگ شیت", ValueType.TEXT);
        add("round.category.code", "کد دستهٔ لاگ شیت", ValueType.TEXT);
        add("round.category.name", "نام دستهٔ لاگ شیت", ValueType.TEXT);
        add("round.status", "وضعیت لاگ شیت (SUBMITTED / APPROVED)", ValueType.TEXT);
        add("round.completedAt", "زمان تکمیل لاگ شیت", ValueType.TIME);
        add("round.submittedAt", "زمان رسیدن لاگ شیت", ValueType.TIME);
        add("round.approvedAt", "زمان تأیید لاگ شیت", ValueType.TIME);
        add("round.completedBy.personnelCode", "کد پرسنلی تکمیل‌کنندهٔ لاگ شیت", ValueType.TEXT);
        add("reading.id", "شناسهٔ ثبت این تجهیز", ValueType.NUMBER);
        add("reading.severity", "شدت ثبت (WARNING / DANGER)", ValueType.TEXT);
        add("reading.filledBy.personnelCode", "کد پرسنلی ثبت‌کنندهٔ این تجهیز", ValueType.TEXT);
        add("asset.condition", "وضعیت سلامت تجهیز", ValueType.TEXT);
        add("request.previousId", "شناسهٔ درخواست قبلی همین دکمه", ValueType.TEXT);
        add("request.id", "شناسهٔ درخواست (UUID)", ValueType.TEXT);
        add("request.time", "زمان درخواست", ValueType.TIME);
        add("action.id", "شناسهٔ دکمه", ValueType.NUMBER);
        add("action.label", "عنوان دکمه", ValueType.TEXT);
        add("requestedBy.username", "نام کاربری درخواست‌دهنده", ValueType.TEXT);
        add("requestedBy.personnelCode", "کد پرسنلی درخواست‌دهنده", ValueType.TEXT);
        ENTRIES.put("requestedBy.fullName",
                new Entry("requestedBy.fullName", "نام درخواست‌دهنده (داده شخصی)", ValueType.TEXT, true));
    }

    private OutboundCatalogue() {
    }

    private static void add(String key, String labelFa, ValueType type) {
        ENTRIES.put(key, new Entry(key, labelFa, type, false));
    }

    public static List<Entry> entries() {
        return List.copyOf(ENTRIES.values());
    }

    public static boolean isKnown(String key) {
        return key != null && (ENTRIES.containsKey(key) || ANSWER_KEY.matcher(key).matches() || isField(key));
    }

    /** Whether this names one of the record's own answers. */
    public static boolean isField(String key) {
        return key != null && FIELD_KEY.matcher(key).matches();
    }

    /** The field a {@code fields.…} key reads, whether it asks for the value or the text. */
    static String fieldKey(String key) {
        String field = key.substring(FIELD_PREFIX.length());
        return field.endsWith(FIELD_TEXT) ? field.substring(0, field.length() - FIELD_TEXT.length()) : field;
    }

    /** Whether a button on this kind of record can send this fact at all. */
    public static boolean isOffered(String key, OutboundSubjectType subject) {
        if (!isKnown(key)) {
            return false;
        }
        return switch (key.substring(0, key.indexOf('.'))) {
            case "need", "source" -> subject == OutboundSubjectType.MAINTENANCE_NEED;
            case "form", "filing" -> subject == OutboundSubjectType.FORM_SUBMISSION;
            case "round" -> subject == OutboundSubjectType.LOG_SHEET || subject == OutboundSubjectType.LOG_SHEET_ASSET;
            case "reading" -> subject == OutboundSubjectType.LOG_SHEET_ASSET;
            case "asset" -> subject != OutboundSubjectType.FORM_SUBMISSION && subject != OutboundSubjectType.LOG_SHEET;
            case "fields" -> subject.hasFields();
            default -> true;
        };
    }

    public static ValueType typeOf(String key) {
        Entry entry = ENTRIES.get(key);
        if (entry != null) {
            return entry.type();
        }
        return ANSWER_KEY.matcher(key == null ? "" : key).matches() ? ValueType.ANSWER : isField(key) ? ValueType.FIELD : null;
    }

    public static boolean isPersonal(String key) {
        Entry entry = ENTRIES.get(key);
        return entry != null && entry.personal();
    }

    public static String labelOf(String key) {
        Entry entry = ENTRIES.get(key);
        if (entry != null) {
            return entry.labelFa();
        }
        if (isField(key)) {
            return "فیلد: " + key.substring(FIELD_PREFIX.length());
        }
        return key != null && key.startsWith("answers.") ? "پاسخ: " + key.substring("answers.".length()) : key;
    }

    /** The question an {@code answers.…} field reads, whether it asks for the value or the text. */
    static String answerKey(String field) {
        String key = field.substring("answers.".length());
        return key.endsWith(ANSWER_LABEL) ? key.substring(0, key.length() - ANSWER_LABEL.length()) : key;
    }

    /** The heading the panel's picker lists a catalogue field under. */
    public static String groupOf(String key) {
        return switch (key.substring(0, key.indexOf('.'))) {
            case "need" -> "نیاز نگهداری";
            case "unit" -> "واحد عملیاتی و سرپرستان";
            case "asset" -> "تجهیز و جایگاه آن";
            case "form", "filing" -> "فرم";
            case "round" -> "لاگ شیت";
            case "reading" -> "ثبت این تجهیز";
            case "source" -> key.startsWith("source.form") || key.startsWith("source.filing")
                    ? "مبدأ نیاز: فرم" : "مبدأ نیاز: آلارم";
            default -> "درخواست، دکمه و درخواست‌دهنده";
        };
    }
}
