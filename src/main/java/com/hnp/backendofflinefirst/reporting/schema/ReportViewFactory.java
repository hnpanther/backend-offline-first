package com.hnp.backendofflinefirst.reporting.schema;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseReason;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.domain.AlarmCloseReason;
import com.hnp.backendofflinefirst.domain.AlarmPriority;
import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.domain.AssetCriticality;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.ReadingBreachCause;
import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
import com.hnp.backendofflinefirst.reporting.schema.Definitions.Owner;
import com.hnp.backendofflinefirst.reporting.schema.Definitions.Question;
import com.hnp.backendofflinefirst.reporting.schema.ReportColumn.Type;
import com.hnp.backendofflinefirst.util.FormSubmissionViewHelper;
import com.hnp.backendofflinefirst.util.LogSheetViewHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Writes the views of the schema «report» from the definitions. A pure function: the same definitions
 * always give the same text, which is how the service knows what has changed.
 *
 * <p>Three rules hold for every view and are what makes a report trustworthy:
 * <ul>
 *   <li>the unit scope is part of the view, so no author can forget it;</li>
 *   <li>only finished work is counted: rounds submitted or approved, filings submitted or approved. A
 *       draft and a voided record are in no view but {@code rounds}, which shows every state by name;</li>
 *   <li>state names come from the same code as the panel's pages.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class ReportViewFactory {

    static final String ROUNDS = "لاگ‌شیت‌ها";
    static final String FORMS = "فرم‌ها";
    static final String FOLLOW_UP = "پیگیری";
    static final String BASE = "اطلاعات پایه";

    private final LogSheetViewHelper roundLabels;
    private final FormSubmissionViewHelper filingLabels;

    public List<ReportView> build(Definitions definitions) {
        List<ReportView> views = new ArrayList<>(List.of(units(), people(), assets(), rounds(), roundAssets(), readings(),
                readingDecisions(), roundAnswers(), filings(), formReadings(), alarms(), needs(), conditions()));
        definitions.classes().forEach(owner -> views.add(classReadings(owner)));
        definitions.templates().forEach(owner -> views.add(templateAnswers(owner)));
        for (Owner form : definitions.forms()) {
            views.add(formAnswers(form));
            ColumnNames groups = new ColumnNames(List.of());
            for (Question question : form.questions()) {
                if (LineGroups.isLines(question.type())) {
                    views.add(formLines(form, question, groups.next("form_" + form.id() + "__", question.key())));
                }
            }
        }
        return List.copyOf(views);
    }

    // ------------------------------------------------------------------ base

    private static ReportView units() {
        return new ReportView("units", BASE, "واحدهای عملیاتی", "هر ردیف یک واحد است.", List.of(
                number("unit_id", "شناسهٔ واحد", "u.id"), text("unit_code", "کد واحد", "u.code"), text("unit_name", "نام واحد", "u.name"),
                number("parent_unit_id", "شناسهٔ واحد بالادست", "u.parent_id"), text("parent_unit_name", "واحد بالادست", "p.name")),
                "FROM public.operational_units u LEFT JOIN public.operational_units p ON p.id = u.parent_id\nWHERE " + inScope("u.id"));
    }

    private static ReportView people() {
        String member = "EXISTS (SELECT 1 FROM public.unit_operators o WHERE o.user_id = p.id AND o.unit_id = ANY ((SELECT report.scope_units())::bigint[]))"
                + " OR EXISTS (SELECT 1 FROM public.unit_supervisors v WHERE v.user_id = p.id AND v.unit_id = ANY ((SELECT report.scope_units())::bigint[]))";
        return new ReportView("people", BASE, "کاربران", "هر ردیف یک کاربر است؛ در گزارش محدود به واحد، فقط اپراتورها و سرپرست‌های همان واحدها.", List.of(
                number("person_id", "شناسهٔ کاربر", "p.id"), text("full_name", "نام", "p.full_name"),
                text("personnel_code", "کد پرسنلی", "p.personnel_code"), bool("is_active", "فعال", "p.active"),
                text("operator_of", "اپراتور واحدهای", "(SELECT string_agg(u.name, '، ' ORDER BY u.name) FROM public.unit_operators o JOIN public.operational_units u ON u.id = o.unit_id WHERE o.user_id = p.id AND " + inScope("u.id") + ")"),
                text("supervisor_of", "سرپرست واحدهای", "(SELECT string_agg(u.name, '، ' ORDER BY u.name) FROM public.unit_supervisors v JOIN public.operational_units u ON u.id = v.unit_id WHERE v.user_id = p.id AND " + inScope("u.id") + ")")),
                "FROM public.users p\nWHERE (SELECT report.scope_all()) OR " + member);
    }

    private static ReportView assets() {
        List<ReportColumn> columns = new ArrayList<>(asset("a.id"));
        columns.addAll(List.of(
                text("asset_name_fa", "نام فارسی تجهیز", "a.asset_name_fa"),
                bool("is_active", "فعال", "a.active"),
                text("criticality", "درجهٔ اهمیت", "a.criticality"),
                text("criticality_label", "درجهٔ اهمیت · فارسی", labels("a.criticality", AssetCriticality.values(), AssetCriticality::labelFa)),
                text("sub_function_code", "کد تابع فرعی", "sf.code"), text("sub_function_name", "تابع فرعی", "sf.name"),
                text("main_function_name", "تابع اصلی", "m.name"),
                text("location_name", "مکان", "l.name")));
        return new ReportView("assets", BASE, "تجهیزها",
                "هر ردیف یک تجهیز است؛ در گزارش محدود به واحد، تجهیزهای مکان‌های واحد و آن‌هایی که در لاگ‌شیت‌هایش بوده‌اند.",
                columns, "FROM public.asset_entries a\nLEFT JOIN public.asset_classes c ON c.id = a.class_id\n"
                + "LEFT JOIN public.sub_functions sf ON sf.id = a.sub_function_id\n"
                + "LEFT JOIN public.main_functions m ON m.id = sf.main_function_id\n"
                + "LEFT JOIN public.plant_systems y ON y.id = coalesce(sf.system_id, m.system_id)\n"
                + "LEFT JOIN public.locations l ON l.id = coalesce(sf.location_id, m.location_id, y.location_id)\nWHERE (SELECT report.scope_all()) OR a.id IN (SELECT id FROM report._scoped_assets)");
    }

    // ------------------------------------------------------------------ rounds

    private ReportView rounds() {
        String entries = "FROM public.log_sheet_entries e WHERE e.log_sheet_id = s.id";
        List<ReportColumn> columns = new ArrayList<>(List.of(
                number("round_id", "شمارهٔ لاگ‌شیت", "s.id"),
                number("template_id", "شناسهٔ قالب", "s.template_id"), text("template_name", "قالب", "s.template_name"),
                text("category_name", "دسته", "s.category_name")));
        columns.addAll(unit());
        columns.addAll(List.of(
                text("status", "وضعیت", "s.status"), text("status_label", "وضعیت · فارسی", roundStatus()),
                bool("is_completed", "انجام‌شده · تکمیل یا تأییدشده", "s.status IN ('SUBMITTED', 'APPROVED')"),
                time("created_at", "زمان صدور", "report.at(s.created_at)"), time("due_at", "مهلت", "report.at(s.due_at)"),
                time("started_at", "زمان شروع", "report.at(s.started_at)"),
                time("completed_at", "زمان تکمیل", "report.at(coalesce(s.completed_at, s.submitted_at))"),
                time("submitted_at", "زمان رسیدن به سرور", "report.at(s.submitted_at)"),
                time("approved_at", "زمان تأیید", "report.at(s.approved_at)"),
                bool("is_late", "پس از مهلت تکمیل شده", "coalesce(s.completed_at, s.submitted_at) > s.due_at"),
                number("completed_by_id", "شناسهٔ تکمیل‌کننده", "s.completed_by_user_id"),
                text("completed_by_name", "تکمیل‌کننده", person("s.completed_by_user_id")),
                text("approved_by_name", "تأییدکننده", person("s.approved_by_user_id")),
                text("notes", "توضیح لاگ‌شیت", "nullif(btrim(s.notes), '')"),
                number("asset_count", "تعداد تجهیز", "(SELECT count(*) " + entries + ")"),
                number("read_count", "تعداد تجهیز قرائت‌شده", "(SELECT count(*) " + entries + " AND e.max_severity IS NOT NULL)"),
                number("breach_count", "تعداد تجهیز خارج از محدوده", "(SELECT count(*) " + entries + " AND e.max_severity IN ('WARNING', 'DANGER'))"),
                number("source_alarm_id", "شمارهٔ آلارمی که از آن صادر شده", "s.source_alarm_id"),
                text("excuse_kind", "نوع عذر · خالی یعنی عذری ندارد", "s.excuse_kind"),
                text("excuse_kind_label", "نوع عذر · فارسی", labels("s.excuse_kind", ExcuseKind.values(), ExcuseKind::label)),
                text("excuse_state", "وضعیت عذر", "s.excuse_state"),
                text("excuse_state_label", "وضعیت عذر · فارسی", labels("s.excuse_state", ExcuseState.values(), ExcuseState::label)),
                text("excuse_reason", "دلیل عذر", labels("x.reason_code", ExcuseReason.values(), ExcuseReason::label)),
                text("excuse_comment", "توضیح عذر", "x.comment")));
        return new ReportView("rounds", ROUNDS, "لاگ‌شیت‌ها",
                "هر ردیف یک لاگ‌شیت است، در هر وضعیتی. برای شمردن کار انجام‌شده is_completed را شرط کنید.",
                columns, "FROM public.log_sheets s\nLEFT JOIN public.operational_units u ON u.id = s.operational_unit_id\n"
                + "LEFT JOIN public.log_sheet_excuses x ON x.log_sheet_id = s.id AND x.state <> 'WITHDRAWN'\nWHERE " + inScope("s.operational_unit_id"));
    }

    private static final String READ_FROM = """
            FROM public.log_sheet_entries e
            JOIN public.log_sheets s ON s.id = e.log_sheet_id
            LEFT JOIN public.operational_units u ON u.id = s.operational_unit_id
            LEFT JOIN public.asset_entries a ON a.id = e.asset_id
            LEFT JOIN public.asset_classes c ON c.id = coalesce(e.class_id, a.class_id)
            """;
    private static final String DONE = "s.status IN ('SUBMITTED', 'APPROVED')";

    /** The round, the asset and the verdict that lead every view of readings. */
    private static List<ReportColumn> read() {
        List<ReportColumn> columns = new ArrayList<>(List.of(
                number("round_id", "شمارهٔ لاگ‌شیت", "s.id"), number("entry_id", "شناسهٔ ردیف تجهیز در لاگ‌شیت", "e.id"),
                time("read_at", "زمان قرائت · تکمیل لاگ‌شیت", "report.at(coalesce(s.completed_at, s.submitted_at))"),
                number("template_id", "شناسهٔ قالب", "s.template_id"), text("template_name", "قالب", "s.template_name")));
        columns.addAll(unit());
        columns.addAll(List.of(number("asset_id", "شناسهٔ تجهیز", "e.asset_id"), text("asset_code", "کد تجهیز", "a.asset_code"),
                text("asset_name", "نام تجهیز", "coalesce(a.asset_name, e.asset_name)"),
                number("class_id", "شناسهٔ کلاس", "coalesce(e.class_id, a.class_id)"), text("class_name", "کلاس", "c.name"),
                text("asset_status", "وضعیت تجهیز در این لاگ‌شیت", "e.max_severity"),
                text("asset_status_label", "وضعیت تجهیز در این لاگ‌شیت · فارسی", severity("e.max_severity")),
                number("read_by_id", "شناسهٔ ثبت‌کننده", "coalesce(e.filled_by_user_id, s.completed_by_user_id)"),
                text("read_by_name", "ثبت‌کننده", person("coalesce(e.filled_by_user_id, s.completed_by_user_id)"))));
        return columns;
    }

    private static ReportView roundAssets() {
        List<ReportColumn> columns = new ArrayList<>(read());
        columns.add(bool("is_read", "قرائت شده", "e.max_severity IS NOT NULL"));
        return new ReportView("round_assets", ROUNDS, "تجهیزهای هر لاگ‌شیت",
                "هر ردیف یک تجهیز در یک لاگ‌شیت انجام‌شده است، چه قرائت شده باشد چه نه.", columns,
                READ_FROM + "WHERE " + DONE + " AND " + inScope("s.operational_unit_id"));
    }

    private static ReportView readings() {
        List<ReportColumn> columns = new ArrayList<>(read());
        columns.addAll(List.of(
                text("parameter_key", "کلید پارامتر", "k.key"),
                text("parameter_label", "نام پارامتر · نام امروز",
                        "coalesce(p.label, a.field_overrides -> k.key ->> 'label', k.key)"),
                text("parameter_unit", "یکای پارامتر در همان لاگ‌شیت", frozenUnit()),
                text("value_text", "مقدار، همان‌طور که خوانده می‌شود", "report.answer_text(k.value)"),
                number("value_number", "مقدار عددی · خالی اگر عدد نباشد", "report.answer_number(k.value)"),
                bool("is_breach", "خارج از محدوده", "coalesce(e.breached_fields @> to_jsonb(k.key), false)"),
                text("breach_cause", "دلیل خارج از محدوده بودن", labels("(e.breach_causes ->> k.key)", ReadingBreachCause.values(), ReadingBreachCause::labelFa))));
        return new ReportView("readings", ROUNDS, "قرائت‌ها، هر پارامتر یک ردیف",
                "هر ردیف مقدار یک پارامتر از یک تجهیز در یک لاگ‌شیت انجام‌شده است. مقدار خالی ردیف ندارد.", columns,
                READ_FROM + "CROSS JOIN LATERAL jsonb_each(e.form_data) k\n"
                        + "LEFT JOIN report._parameters p ON p.class_id = coalesce(e.class_id, a.class_id) AND p.field_key = k.key\n"
                        + "WHERE " + DONE + " AND e.max_severity IS NOT NULL AND report.answer_text(k.value) IS NOT NULL AND " + inScope("s.operational_unit_id"));
    }

    /** V87: what a supervisor decided about one asset's reading, and whose reading gave way. */
    private static ReportView readingDecisions() {
        List<ReportColumn> columns = new ArrayList<>(List.of(
                number("decision_id", "شمارهٔ تصمیم", "d.id"), number("round_id", "شمارهٔ لاگ‌شیت", "s.id"),
                number("entry_id", "شناسهٔ ردیف تجهیز در لاگ‌شیت", "e.id"),
                time("decided_at", "زمان تصمیم", "report.at(d.decided_at)"),
                text("kind", "نوع تصمیم", "d.kind"),
                text("kind_label", "نوع تصمیم · فارسی", labels("d.kind", ReadingDecisionKind.values(), ReadingDecisionKind::label)),
                text("reason", "دلیل", "d.reason"),
                number("decided_by_id", "شناسهٔ تصمیم‌گیرنده", "d.decided_by_user_id"),
                text("decided_by_name", "تصمیم‌گیرنده", person("d.decided_by_user_id")),
                number("removed_from_id", "شناسهٔ کسی که ثبتش کنار رفت", "r.recorded_by_user_id"),
                text("removed_from_name", "کسی که ثبتش کنار رفت · خالی اگر ثبتی نبود", person("r.recorded_by_user_id")),
                number("template_id", "شناسهٔ قالب", "s.template_id"), text("template_name", "قالب", "s.template_name")));
        columns.addAll(unit());
        columns.addAll(List.of(number("asset_id", "شناسهٔ تجهیز", "e.asset_id"), text("asset_code", "کد تجهیز", "a.asset_code"),
                text("asset_name", "نام تجهیز", "coalesce(a.asset_name, e.asset_name)")));
        return new ReportView("reading_decisions", ROUNDS, "تصمیم‌های سرپرست دربارهٔ ثبت‌ها",
                "هر ردیف یک تصمیم است: رد، اصلاح، بازگرداندن یا انتخاب ثبت دیگری برای یک تجهیز. یک تجهیز می‌تواند چند تصمیم داشته باشد؛ آخرین آن‌ها معتبر است.",
                columns, "FROM public.log_sheet_reading_decisions d\nJOIN public.log_sheet_entries e ON e.id = d.log_sheet_entry_id\n"
                + "JOIN public.log_sheets s ON s.id = d.log_sheet_id\nLEFT JOIN public.operational_units u ON u.id = s.operational_unit_id\n"
                + "LEFT JOIN public.asset_entries a ON a.id = e.asset_id\n"
                + "LEFT JOIN public.log_sheet_entry_revisions r ON r.id = d.removed_revision_id\nWHERE " + DONE + " AND " + inScope("s.operational_unit_id"));
    }

    /** The unit frozen with the round; the row's own definition when the round issued one per asset. */
    private static String frozenUnit() {
        return """
                CASE WHEN s.entry_schema ->> 'version' = '1' THEN (
                        SELECT d ->> 'unit' FROM jsonb_array_elements(s.entry_schema -> 'definitions' -> (s.entry_schema -> 'byAsset' ->> e.asset_id::text)::int) d
                         WHERE d ->> 'key' = k.key LIMIT 1)
                     ELSE coalesce((SELECT d ->> 'unit' FROM jsonb_array_elements(CASE jsonb_typeof(s.field_definitions_snapshot) WHEN 'array' THEN s.field_definitions_snapshot ELSE '[]' END) d
                         WHERE d ->> 'key' = k.key AND (d ->> 'classId')::bigint = coalesce(e.class_id, a.class_id) LIMIT 1), p.unit) END""";
    }

    private static ReportView classReadings(Owner owner) {
        List<ReportColumn> columns = new ArrayList<>(read());
        answers(columns, owner.questions(), "p_", "e.form_data");
        return new ReportView("class_" + owner.id(), ROUNDS, "قرائت‌های کلاس " + owner.name(),
                "هر ردیف یک تجهیز قرائت‌شده در یک لاگ‌شیت انجام‌شده است و هر پارامتر کلاس یک ستون. پارامتری که فقط برای یک تجهیز اضافه شده، در readings است.",
                columns, READ_FROM + "WHERE coalesce(e.class_id, a.class_id) = " + owner.id() + " AND " + DONE
                + " AND e.max_severity IS NOT NULL AND " + inScope("s.operational_unit_id"));
    }

    private static List<ReportColumn> round() {
        List<ReportColumn> columns = new ArrayList<>(List.of(number("round_id", "شمارهٔ لاگ‌شیت", "s.id"),
                time("completed_at", "زمان تکمیل", "report.at(coalesce(s.completed_at, s.submitted_at))"),
                number("template_id", "شناسهٔ قالب", "s.template_id"), text("template_name", "قالب", "s.template_name")));
        columns.addAll(unit());
        columns.add(text("completed_by_name", "تکمیل‌کننده", person("s.completed_by_user_id")));
        return columns;
    }

    private static final String ROUND_FROM = "FROM public.log_sheets s\nLEFT JOIN public.operational_units u ON u.id = s.operational_unit_id\n";

    private static ReportView roundAnswers() {
        List<ReportColumn> columns = new ArrayList<>(round());
        columns.addAll(List.of(text("question_key", "کلید پرسش", "k.key"),
                text("question_label", "متن پرسش در همان لاگ‌شیت", "coalesce((SELECT d ->> 'label' FROM jsonb_array_elements(CASE jsonb_typeof(s.sheet_field_definitions_snapshot) WHEN 'array' THEN s.sheet_field_definitions_snapshot ELSE '[]' END) d WHERE d ->> 'key' = k.key LIMIT 1), k.key)"),
                text("value_text", "پاسخ، همان‌طور که خوانده می‌شود", "report.answer_text(k.value)"),
                number("value_number", "پاسخ عددی · خالی اگر عدد نباشد", "report.answer_number(k.value)")));
        return new ReportView("round_answers", ROUNDS, "پاسخ پرسش‌های خود لاگ‌شیت",
                "هر ردیف پاسخ یک پرسش از یک لاگ‌شیت انجام‌شده است؛ لاگ‌شیت‌های بدون قالب هم هستند.", columns,
                ROUND_FROM + "CROSS JOIN LATERAL jsonb_each(CASE jsonb_typeof(s.sheet_form_data) WHEN 'object' THEN s.sheet_form_data ELSE '{}' END) k\n"
                        + "WHERE " + DONE + " AND report.answer_text(k.value) IS NOT NULL AND " + inScope("s.operational_unit_id"));
    }

    private static ReportView templateAnswers(Owner owner) {
        List<ReportColumn> columns = new ArrayList<>(round());
        answers(columns, owner.questions(), "q_", "s.sheet_form_data");
        return new ReportView("template_" + owner.id(), ROUNDS, "پرسش‌های قالب " + owner.name(),
                "هر ردیف یک لاگ‌شیت انجام‌شدهٔ این قالب است و هر پرسش یک ستون.", columns,
                ROUND_FROM + "WHERE s.template_id = " + owner.id() + " AND " + DONE + " AND " + inScope("s.operational_unit_id"));
    }

    // ------------------------------------------------------------------ filings

    private static final String FILED_FROM = """
            FROM public.form_submissions s
            JOIN public.form_definitions d ON d.id = s.form_definition_id
            LEFT JOIN public.operational_units u ON u.id = s.subject_unit_id
            """;

    private List<ReportColumn> filing() {
        List<ReportColumn> columns = new ArrayList<>(List.of(number("filing_id", "شمارهٔ فرم ثبت‌شده", "s.id"),
                text("status", "وضعیت", "s.status"),
                // Both halves come from the panel's own helper, so only a filing that waits is called waiting.
                text("status_label", "وضعیت · فارسی", "CASE WHEN s.approval_policy = 'REQUIRED' THEN "
                        + labels("s.status", FormSubmissionStatus.values(), status -> filingLabels.statusLabelOf(status, "REQUIRED")) + " ELSE "
                        + labels("s.status", FormSubmissionStatus.values(), filingLabels::statusLabel) + " END"),
                bool("is_accepted", "پذیرفته‌شده · اگر تأیید لازم است، تأیید شده", "s.status = 'APPROVED' OR coalesce(s.approval_policy, 'OPTIONAL') <> 'REQUIRED'")));
        columns.addAll(unit());
        columns.addAll(List.of(
                text("reporter_unit_name", "واحد گزارش‌دهنده", "(SELECT r.name FROM public.operational_units r WHERE r.id = s.reporter_unit_id)"),
                number("follow_up_unit_id", "شناسهٔ واحد پیگیری", "s.follow_up_unit_id"),
                text("follow_up_unit_name", "واحد پیگیری", "(SELECT f.name FROM public.operational_units f WHERE f.id = s.follow_up_unit_id)"),
                bool("is_awaiting_asset", "منتظر شناسایی تجهیز", "s.awaiting_asset"),
                number("reported_by_id", "شناسهٔ گزارش‌دهنده", "s.reported_by_user_id"),
                text("reported_by_name", "گزارش‌دهنده", "coalesce(" + person("s.reported_by_user_id") + ", s.reported_by_name)"),
                time("submitted_at", "زمان ثبت", "report.at(s.submitted_at)"), time("approved_at", "زمان تأیید", "report.at(s.approved_at)"),
                text("approved_by_name", "تأییدکننده", person("s.approved_by_user_id")),
                text("permit_number", "شمارهٔ استعلام", "s.verification_number"),
                time("valid_from", "اعتبار از", "report.at(s.verification_valid_from)"), time("valid_until", "اعتبار تا", "report.at(s.verification_valid_until)"),
                time("work_ended_at", "پایان کار", "report.at(s.verification_closed_at)")));
        return columns;
    }

    private ReportView filings() {
        List<ReportColumn> columns = new ArrayList<>(List.of(number("form_id", "شناسهٔ فرم", "d.id"), text("form_title", "فرم", "d.title"), text("form_code", "کد فرم", "d.code")));
        columns.addAll(filing());
        return new ReportView("filings", FORMS, "فرم‌های ثبت‌شده",
                "هر ردیف یک فرم ثبت نهایی یا تأییدشده است. پیش‌نویس و ابطال‌شده نیست.", columns, FILED_FROM + "WHERE " + filed());
    }

    private ReportView formAnswers(Owner form) {
        List<ReportColumn> columns = new ArrayList<>(filing());
        answers(columns, form.questions(), "q_", "s.form_data");
        return new ReportView("form_" + form.id(), FORMS, "فرم " + form.name(),
                "هر ردیف یک بار ثبت این فرم است و هر پرسش یک ستون. پیش‌نویس و ابطال‌شده نیست.", columns,
                FILED_FROM + "WHERE s.form_definition_id = " + form.id() + " AND " + filed());
    }

    private ReportView formLines(Owner form, Question group, String name) {
        List<ReportColumn> columns = new ArrayList<>(filing());
        columns.add(number("line_number", "شمارهٔ ردیف", "l.n"));
        List<LineGroups.Column> own = LineGroups.columns(group.validation());
        if (LineGroups.isAssetParameters(group.validation())) {
            String asset = "s.form_data -> " + literal(LineGroups.assetFieldKey(group.validation()));
            String value = own.stream().filter(LineGroups.Column::followsParameter).findFirst()
                    .map(column -> "coalesce(l.line -> " + literal(column.key()) + ", l.line -> 'parameterValue')").orElse("l.line -> 'parameterValue'");
            columns.addAll(List.of(number("asset_id", "شناسهٔ تجهیز", "report.answer_number(" + asset + " -> 'assetId')::bigint"),
                    text("asset_name", "تجهیز", "report.answer_text(" + asset + ")"), text("asset_code", "کد تجهیز", "nullif(" + asset + " ->> 'code', '')"),
                    text("parameter_key", "کلید پارامتر", "l.line ->> 'parameterKey'"), text("parameter_label", "پارامتر", "l.line ->> 'parameterLabel'"),
                    text("parameter_unit", "یکای پارامتر", "l.line ->> 'parameterUnit'"),
                    text("value_text", "مقدار، همان‌طور که خوانده می‌شود", "report.answer_text(" + value + ")"),
                    number("value_number", "مقدار عددی · خالی اگر عدد نباشد", "report.answer_number(" + value + ")"),
                    text("value_status_label", "وضعیت مقدار", severity("(l.line ->> 'parameterSeverity')"))));
        }
        answers(columns, own.stream().filter(column -> !column.followsParameter())
                .map(column -> new Question(0, column.key(), column.label(), column.dataType(), null, true, column.validation(), List.of())).toList(), "c_", "l.line");
        return new ReportView(name, FORMS, "فرم " + form.name() + " — ردیف‌های " + group.label(),
                "هر ردیف یک سطر از جدول «" + group.label() + "» است.", columns,
                FILED_FROM + "CROSS JOIN LATERAL jsonb_array_elements(CASE jsonb_typeof(s.form_data -> " + literal(group.key()) + ") WHEN 'array' THEN s.form_data -> "
                        + literal(group.key()) + " ELSE '[]' END) WITH ORDINALITY l(line, n)\nWHERE s.form_definition_id = " + form.id() + " AND " + filed());
    }

    private static ReportView formReadings() {
        List<ReportColumn> columns = new ArrayList<>(List.of(number("filing_id", "شمارهٔ فرم ثبت‌شده", "r.form_submission_id"),
                time("read_at", "زمان ثبت", "report.at(r.read_at)"), number("asset_id", "شناسهٔ تجهیز", "r.asset_id"),
                text("asset_code", "کد تجهیز", "a.asset_code"), text("asset_name", "نام تجهیز", "coalesce(a.asset_name, r.asset_name)"),
                text("parameter_key", "کلید پارامتر", "r.field_key"), text("parameter_label", "نام پارامتر", "r.field_label"), text("parameter_unit", "یکای پارامتر", "r.field_unit"),
                text("value_text", "مقدار", "r.value_text"), number("value_number", "مقدار عددی · خالی اگر عدد نباشد", "r.numeric_value"),
                bool("is_breach", "خارج از محدوده", "coalesce(r.severity IN ('WARNING', 'DANGER'), false)"),
                text("breach_cause", "دلیل خارج از محدوده بودن", labels("r.breach_cause", ReadingBreachCause.values(), ReadingBreachCause::labelFa))));
        columns.addAll(unit());
        return new ReportView("form_readings", FORMS, "قرائت‌های ثبت‌شده با فرم",
                "هر ردیف مقدار یک پارامتر تجهیز است که در یک فرم پذیرفته‌شده ثبت شده.", columns,
                "FROM public.form_parameter_readings r\nLEFT JOIN public.asset_entries a ON a.id = r.asset_id\n"
                        + "LEFT JOIN public.operational_units u ON u.id = r.operational_unit_id\nWHERE r.active AND NOT r.superseded AND " + inScope("r.operational_unit_id"));
    }

    private static String filed() {
        // As the panel's list: the filing unit, and the unit the filing was referred to (V92).
        return "s.status IN ('SUBMITTED', 'APPROVED') AND (" + inScope("s.subject_unit_id") + " OR " + inScope("s.follow_up_unit_id") + ")";
    }

    // ------------------------------------------------------------------ follow-up

    private static ReportView alarms() {
        List<ReportColumn> columns = new ArrayList<>(List.of(number("alarm_id", "شمارهٔ آلارم", "x.id")));
        columns.addAll(asset("x.asset_id", "coalesce(a.asset_name, x.asset_name)"));
        columns.addAll(List.of(text("parameter_key", "کلید پارامتر", "x.field_key"), text("parameter_label", "پارامتر", "x.field_label"),
                text("parameter_unit", "یکای پارامتر", "x.field_unit")));
        columns.addAll(unit());
        columns.addAll(List.of(text("state", "وضعیت", "x.state"),
                text("state_label", "وضعیت · فارسی", "CASE x.state WHEN 'OPEN' THEN 'تعیین تکلیف نشده' WHEN 'ACKNOWLEDGED' THEN 'در حال پیگیری' WHEN 'CLOSED' THEN 'بسته' END"),
                bool("is_live", "هنوز بسته نشده", "x.state <> 'CLOSED'"),
                text("severity", "شدت", "x.severity"), text("severity_label", "شدت · فارسی", severity("x.severity")),
                text("priority", "اولویت", "x.priority"), text("priority_label", "اولویت · فارسی", labels("x.priority", AlarmPriority.values(), AlarmPriority::labelFa)),
                number("occurrence_count", "تعداد تکرار", "x.occurrence_count"),
                time("raised_at", "زمان ایجاد", "report.at(x.created_at)"), time("first_reading_at", "نخستین قرائت", "report.at(x.first_reading_at)"),
                time("last_reading_at", "آخرین قرائت", "report.at(x.last_reading_at)"), text("last_value", "آخرین مقدار", "x.last_value"),
                time("acknowledged_at", "زمان دیده‌شدن", "report.at(x.acknowledged_at)"), text("acknowledged_by_name", "دیده‌شده توسط", person("x.acknowledged_by_user_id")),
                time("returned_to_normal_at", "بازگشت به عادی", "report.at(x.returned_to_normal_at)"),
                time("closed_at", "زمان بسته‌شدن", "report.at(x.closed_at)"),
                text("close_reason_label", "دلیل بسته‌شدن", labels("x.close_reason", AlarmCloseReason.values(), AlarmCloseReason::labelFa)),
                text("close_comment", "توضیح بسته‌شدن", "x.close_comment"),
                number("round_id", "شمارهٔ لاگ‌شیت", "x.log_sheet_id"), number("filing_id", "شمارهٔ فرم ثبت‌شده", "x.form_submission_id")));
        return new ReportView("alarms", FOLLOW_UP, "آلارم‌ها", "هر ردیف یک آلارم است، باز یا بسته.", columns,
                followUpFrom("public.alarms x") + "WHERE " + inScope("x.operational_unit_id"));
    }

    private static ReportView needs() {
        List<ReportColumn> columns = new ArrayList<>(List.of(number("need_id", "شمارهٔ نیاز", "x.id")));
        columns.addAll(asset("x.asset_id", "coalesce(a.asset_name, x.asset_name)"));
        columns.addAll(unit());
        columns.addAll(List.of(text("need_type", "نوع نیاز", "coalesce(x.need_type_label, x.need_type_code)"),
                text("state", "وضعیت", "x.state"), text("state_label", "وضعیت · فارسی", labels("x.state", MaintenanceNeedState.values(), MaintenanceNeedState::labelFa)),
                bool("is_live", "هنوز بسته نشده", "x.state IN ('OPEN', 'IN_PROGRESS')"),
                text("priority", "اولویت", "x.priority"), text("priority_label", "اولویت · فارسی", labels("x.priority", MaintenanceNeedPriority.values(), MaintenanceNeedPriority::labelFa)),
                text("description", "شرح", "x.description"), time("raised_at", "زمان ثبت", "report.at(x.raised_at)"),
                text("raised_by_name", "ثبت‌کننده", person("x.raised_by_user_id")), time("started_at", "زمان شروع کار", "report.at(x.started_at)"),
                time("closed_at", "زمان بسته‌شدن", "report.at(x.closed_at)"), text("closed_by_name", "بسته‌شده توسط", person("x.closed_by_user_id")),
                text("close_note", "توضیح بسته‌شدن", "x.close_note"),
                text("owner_units", "واحدهای مسئول", needUnits("OWNER")), text("reporter_unit", "واحد گزارش‌دهنده", needUnits("REPORTER")),
                number("filing_id", "شمارهٔ فرم ثبت‌شده", "x.form_submission_id"), number("alarm_id", "شمارهٔ آلارم", "x.alarm_id")));
        return new ReportView("maintenance_needs", FOLLOW_UP, "نیازهای نگهداری", "هر ردیف یک نیاز نگهداری است، باز یا بسته.", columns,
                followUpFrom("public.asset_maintenance_needs x") + "WHERE ((SELECT report.scope_all()) OR EXISTS (SELECT 1 FROM public.maintenance_need_units nu"
                        + " WHERE nu.need_id = x.id AND nu.unit_id = ANY ((SELECT report.scope_units())::bigint[])))");
    }

    private static String needUnits(String role) {
        return "(SELECT string_agg(coalesce(mu.name, mu.code), '، ' ORDER BY mu.id) FROM public.maintenance_need_units nu"
                + " JOIN public.operational_units mu ON mu.id = nu.unit_id WHERE nu.need_id = x.id AND nu.role = '" + role + "')";
    }

    private static ReportView conditions() {
        List<ReportColumn> columns = new ArrayList<>(asset("a.id"));
        columns.addAll(List.of(text("condition", "وضعیت", "coalesce(x.effective_state, 'NORMAL')"),
                text("condition_label", "وضعیت · فارسی", labels("coalesce(x.effective_state, 'NORMAL')", AssetConditionState.values(), AssetConditionState::labelFa)),
                bool("is_reviewed", "یک نفر آن را تعیین کرده", "x.reviewed_state IS NOT NULL"), time("changed_at", "آخرین تغییر", "report.at(x.updated_at)")));
        return new ReportView("asset_conditions", FOLLOW_UP, "وضعیت تجهیزها",
                "هر ردیف یک تجهیز فعال با وضعیت امروزش است؛ در گزارش محدود به واحد، تجهیزهای مکان‌های همان واحد.", columns,
                "FROM public.asset_entries a\nLEFT JOIN public.asset_conditions x ON x.asset_id = a.id\nLEFT JOIN public.asset_classes c ON c.id = a.class_id\n"
                        + "WHERE a.active AND ((SELECT report.scope_all()) OR a.sub_function_id IN (SELECT id FROM report._scoped_sub_functions))");
    }

    private static String followUpFrom(String table) {
        return "FROM " + table + "\nLEFT JOIN public.asset_entries a ON a.id = x.asset_id\nLEFT JOIN public.asset_classes c ON c.id = a.class_id\n"
                + "LEFT JOIN public.operational_units u ON u.id = x.operational_unit_id\n";
    }

    // ------------------------------------------------------------------ questions to columns

    private static void answers(List<ReportColumn> columns, List<Question> questions, String prefix, String data) {
        ColumnNames names = new ColumnNames(columns);
        for (Question question : questions.stream().sorted(java.util.Comparator.comparingLong(Question::id)).toList()) {
            if (LineGroups.isLines(question.type())) {
                continue;
            }
            String answer = data + " -> " + literal(question.key());
            String name = names.next(prefix, question.key());
            String label = question.label() + (question.unit() == null || question.unit().isBlank() ? "" : " · " + question.unit())
                    + (question.enabled() ? "" : " · غیرفعال‌شده");
            switch (question.type()) {
                case "number", "calculated" -> columns.add(number(name, label, "report.answer_number(" + answer + ")"));
                case "checkbox" -> columns.add(bool(name, label, "report.answer_boolean(" + answer + ")"));
                case "datetime" -> columns.add(time(name, label, "report.answer_time(" + answer + ")"));
                case "image", "audio", "video" -> columns.add(number(name, label + " · تعداد فایل", "report.answer_files(" + answer + ")"));
                case "multiselect" -> {
                    columns.add(text(name, label, "report.answer_text(" + answer + ")"));
                    columns.add(new ReportColumn(names.companion(name, "_items"), label + " · فهرست", Type.LIST, "report.answer_items(" + answer + ")"));
                }
                case "lookup" -> {
                    columns.add(text(name, label, "report.answer_text(" + answer + ")"));
                    columns.add(text(names.companion(name, "_code"), label + " · کد", "nullif(" + answer + " ->> 'code', '')"));
                    columns.add(text(names.companion(name, "_note"), label + " · غیرفعال یا خارج از فهرست",
                            "CASE " + answer + " ->> 'state' WHEN 'INACTIVE' THEN 'غیرفعال' WHEN 'UNKNOWN' THEN 'خارج از فهرست' END"));
                }
                case "lookupmulti" -> {
                    columns.add(text(name, label, "report.answer_text(" + answer + ")"));
                    columns.add(new ReportColumn(names.companion(name, "_codes"), label + " · کدها", Type.LIST, "report.answer_items(" + answer + ", 'code')"));
                }
                case "asset" -> {
                    columns.add(text(name, label, "report.answer_text(" + answer + ")"));
                    columns.add(text(names.companion(name, "_code"), label + " · کد", "nullif(" + answer + " ->> 'code', '')"));
                    columns.add(number(names.companion(name, "_id"), label + " · شناسهٔ تجهیز", "report.answer_number(" + answer + " -> 'assetId')::bigint"));
                }
                case "unit" -> {
                    columns.add(text(name, label, "report.answer_text(" + answer + ")"));
                    columns.add(text(names.companion(name, "_code"), label + " · کد", "nullif(" + answer + " ->> 'code', '')"));
                    columns.add(number(names.companion(name, "_id"), label + " · شناسهٔ واحد", "report.answer_number(" + answer + " -> 'unitId')::bigint"));
                }
                case "signature" -> {
                    columns.add(text(name, label + " · امضاکننده", person("report.answer_number(" + answer + " -> 'signedByUserId')::bigint")));
                    columns.add(time(names.companion(name, "_at"), label + " · زمان امضا", "report.at(report.answer_number(" + answer + " -> 'signedAt')::bigint)"));
                }
                default -> columns.add(text(name, label, "report.answer_text(" + answer + ")"));
            }
            // Old answers of another type would be NULL in the typed column; this one still shows them.
            if (!question.formerly().isEmpty() && columns.stream().anyMatch(c -> c.name().equals(name) && c.type() != Type.TEXT)) {
                columns.add(text(names.companion(name, "_text"), label + " · متن همهٔ پاسخ‌ها، چون نوع پرسش عوض شده", "report.answer_text(" + answer + ")"));
            }
        }
    }

    // ------------------------------------------------------------------ expressions

    /** Uncorrelated on purpose: PostgreSQL asks each once per statement, not once per row. */
    private static String inScope(String unit) {
        return "((SELECT report.scope_all()) OR " + unit + " = ANY ((SELECT report.scope_units())::bigint[]))";
    }

    private static List<ReportColumn> unit() {
        return List.of(number("unit_id", "شناسهٔ واحد", "u.id"), text("unit_code", "کد واحد", "u.code"), text("unit_name", "واحد", "u.name"));
    }

    private static List<ReportColumn> asset(String id) {
        return asset(id, "a.asset_name");
    }

    private static List<ReportColumn> asset(String id, String name) {
        return List.of(number("asset_id", "شناسهٔ تجهیز", id), text("asset_code", "کد تجهیز", "a.asset_code"), text("asset_name", "نام تجهیز", name),
                number("class_id", "شناسهٔ کلاس", "a.class_id"), text("class_name", "کلاس", "c.name"));
    }

    private static String person(String id) {
        return "(SELECT n.full_name FROM public.users n WHERE n.id = " + id + ")";
    }

    private static String severity(String value) {
        return "CASE " + value + " WHEN 'OK' THEN 'عادی' WHEN 'WARNING' THEN 'هشدار' WHEN 'DANGER' THEN 'خطر' END";
    }

    private String roundStatus() {
        return labels("s.status", LogSheetStatus.values(), roundLabels::statusLabel);
    }

    private static <E extends Enum<E>> String labels(String value, E[] all, Function<E, String> label) {
        StringBuilder sql = new StringBuilder("CASE ").append(value);
        for (E one : all) {
            sql.append(" WHEN ").append(literal(one.name())).append(" THEN ").append(literal(label.apply(one)));
        }
        return sql.append(" END").toString();
    }

    static String literal(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    private static ReportColumn number(String name, String label, String sql) {
        return new ReportColumn(name, label, Type.NUMBER, sql);
    }

    private static ReportColumn text(String name, String label, String sql) {
        return new ReportColumn(name, label, Type.TEXT, sql);
    }

    private static ReportColumn bool(String name, String label, String sql) {
        return new ReportColumn(name, label, Type.BOOLEAN, sql);
    }

    private static ReportColumn time(String name, String label, String sql) {
        return new ReportColumn(name, label, Type.TIME, sql);
    }
}
