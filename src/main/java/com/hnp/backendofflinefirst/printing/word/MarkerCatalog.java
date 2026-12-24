package com.hnp.backendofflinefirst.printing.word;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What a template of one owner may name: the facts of its records and its questions as they are defined
 * today. It drives the guide beside the upload, the check of an uploaded file and the ready-made
 * template, so the three can never offer different names.
 *
 * @param round          the owner's records are log sheets
 * @param strict         an unknown question is an error; false for log sheets without a template, whose
 *                       questions differ from one to the next
 * @param assetQuestions parameters of every asset class, for a row that repeats per asset
 */
public record MarkerCatalog(boolean round, boolean strict, String title, List<Question> questions,
                            List<Question> assetQuestions, Set<String> classNames) {

    public MarkerCatalog {
        questions = List.copyOf(questions);
        assetQuestions = List.copyOf(assetQuestions);
        classNames = Set.copyOf(classNames);
    }

    /** @param columns the columns of a repeating group; empty for any other type */
    public record Question(String key, String label, String dataType, List<String> options, boolean active,
                           boolean parameterGroup, List<Column> columns, String group) {
        public Question {
            options = List.copyOf(options);
            columns = List.copyOf(columns);
        }

        public boolean lines() {
            return "lines".equals(dataType);
        }

        public boolean signature() {
            return "signature".equals(dataType);
        }

        public boolean image() {
            return "image".equals(dataType);
        }
    }

    public record Column(String key, String label, String dataType) {
    }

    /** One line of the guide. */
    public record Entry(String marker, String meaning, String group) {
    }

    /** Columns every row of an asset-parameter group has beside the ones the form declares. */
    static final Map<String, String> PARAMETER_COLUMNS = ordered("parameter", "نام پارامتر", "value", "مقدار",
            "unit", "واحد", "band", "محدوده مجاز", "severity", "وضعیت");

    private static final Map<String, String> COMMON_FACTS = ordered("org.name", "نام سازمان", "org.logo", "نشان سازمان",
            "print.at", "زمان چاپ", "print.by", "چاپ‌کننده", "document.code", "کد سند", "document.revision", "بازنگری سند");
    private static final Map<String, String> FORM_FACTS = ordered("form.title", "عنوان فرم", "form.code", "کد فرم",
            "form.id", "شماره ثبت", "form.number", "شماره سند", "form.status", "وضعیت", "form.unit", "واحد ثبت‌کننده",
            "form.reporter", "ثبت‌کننده", "form.lastEditor", "آخرین ذخیره‌کننده", "form.createdAt", "زمان ایجاد",
            "form.submittedAt", "زمان ثبت نهایی", "form.approver", "تأییدکننده", "form.approvedAt", "زمان تأیید",
            "form.validFrom", "اعتبار از", "form.validUntil", "اعتبار تا");
    private static final Map<String, String> ROUND_FACTS = ordered("round.title", "عنوان", "round.id", "شماره لاگ‌شیت",
            "round.status", "وضعیت", "round.unit", "واحد مسئول", "round.category", "دسته", "round.scope", "محدوده",
            "round.operator", "انجام‌دهنده", "round.assignee", "مسئول انجام", "round.dueAt", "مهلت",
            "round.startedAt", "زمان شروع", "round.completedAt", "زمان تکمیل", "round.approver", "تأییدکننده",
            "round.approvedAt", "زمان تأیید", "round.assetCount", "تعداد تجهیز", "round.readCount", "تجهیز ثبت‌شده",
            "round.excuse", "عذر", "round.notes", "یادداشت");

    public Map<String, String> facts() {
        Map<String, String> facts = new LinkedHashMap<>(round ? ROUND_FACTS : FORM_FACTS);
        facts.putAll(COMMON_FACTS);
        return facts;
    }

    boolean knowsFact(String name) {
        return facts().keySet().stream().anyMatch(name::equalsIgnoreCase);
    }

    Question question(String key) {
        return find(questions, key);
    }

    Question assetQuestion(String key) {
        return find(assetQuestions, key);
    }

    private static Question find(List<Question> among, String key) {
        Question retired = null;
        for (Question question : among) {
            if (question.key().equalsIgnoreCase(key)) {
                if (question.active()) {
                    return question;
                }
                retired = question;
            }
        }
        return retired;
    }

    /** The closest name to a mistyped one, or null when nothing is close. */
    String nearest(String wrong) {
        List<String> names = new ArrayList<>(facts().keySet());
        for (Question question : questions) {
            names.add(question.key());
            question.columns().forEach(column -> names.add(question.key() + "." + column.key()));
        }
        assetQuestions.forEach(question -> names.add(question.key()));
        String best = null;
        int least = Math.max(2, wrong.length() / 3) + 1;
        for (String name : names) {
            int distance = distance(wrong.toLowerCase(Locale.ROOT), name.toLowerCase(Locale.ROOT));
            if (distance < least) {
                least = distance;
                best = name;
            }
        }
        return best;
    }

    private static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            int[] row = new int[b.length() + 1];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                row[j] = Math.min(Math.min(row[j - 1], previous[j]) + 1,
                        previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            previous = row;
        }
        return previous[b.length()];
    }

    /** Everything the guide lists, in the order an administrator meets it. */
    public List<Entry> guide() {
        List<Entry> entries = new ArrayList<>();
        facts().forEach((name, meaning) -> entries.add(new Entry(write(name), meaning, "اطلاعات سند")));
        for (Question question : questions) {
            if (question.active()) {
                describe(entries, question, "پرسش‌ها");
            }
        }
        entries.add(new Entry("{{question.label}} · {{question.value}} · {{question.unit}}",
                "یک سطر جدول برای همهٔ پرسش‌ها، بدون نوشتن کلید هر کدام", "سطرهای تکرارشونده"));
        if (round) {
            entries.add(new Entry("{{asset.name}} · {{asset.code}} · {{asset.position}} · {{asset.class}} · {{asset.status}} · {{asset.operator}}",
                    "یک سطر جدول برای هر تجهیز؛ کلید پارامترها در همان سطر نوشته می‌شود", "سطرهای تکرارشونده"));
            entries.add(new Entry("{{assets:نام کلاس}}", "در سطر تجهیزها: فقط تجهیزهای همین کلاس", "سطرهای تکرارشونده"));
            entries.add(new Entry("{{reading.asset}} · {{reading.label}} · {{reading.value}} · {{reading.unit}} · {{reading.status}}",
                    "یک سطر جدول برای هر قرائت همهٔ تجهیزها", "سطرهای تکرارشونده"));
        }
        entries.add(new Entry("{{#}}", "شمارهٔ سطر در سطر تکرارشونده", "سطرهای تکرارشونده"));
        entries.add(new Entry("{{rows:10}}", "در سطر تکرارشونده: دست‌کم ۱۰ سطر، بقیه خالی", "سطرهای تکرارشونده"));
        for (Question question : assetQuestions) {
            if (question.active()) {
                describe(entries, question, "پارامترهای تجهیز · " + question.group());
            }
        }
        return entries;
    }

    private static void describe(List<Entry> entries, Question question, String group) {
        String key = question.key();
        if (question.lines()) {
            if (question.parameterGroup()) {
                PARAMETER_COLUMNS.forEach((column, meaning) ->
                        entries.add(new Entry(write(key + "." + column), question.label() + " · " + meaning, group)));
            }
            question.columns().forEach(column ->
                    entries.add(new Entry(write(key + "." + column.key()), question.label() + " · " + column.label(), group)));
            return;
        }
        entries.add(new Entry(write(key), question.label(), group));
        if (question.signature()) {
            entries.add(new Entry(write(key + ".signer"), question.label() + " · نام امضاکننده", group));
            entries.add(new Entry(write(key + ".signedAt"), question.label() + " · زمان امضا", group));
            entries.add(new Entry(write(key + ".check"), question.label() + " · اعتبار امضا", group));
        } else if (question.image()) {
            entries.add(new Entry(write(key + ".image:6"), question.label() + " · با عرض ۶ سانتی‌متر", group));
        } else {
            question.options().stream().limit(12).forEach(option -> entries.add(
                    new Entry(write(key + ".is:" + option), question.label() + " · تیک گزینهٔ «" + option + "»", group)));
        }
    }

    static String write(String inside) {
        return "{{" + inside + "}}";
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return java.util.Collections.unmodifiableMap(map);
    }
}
