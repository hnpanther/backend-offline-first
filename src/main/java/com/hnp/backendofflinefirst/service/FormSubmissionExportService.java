package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormSubmissionListRow;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import com.hnp.backendofflinefirst.util.ExcelUtils.ReportSheet;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The form-filing list as an Excel file: the same rows as the page — same form, status, scope and
 * order ({@code updated_at DESC, id DESC}) — up to the export ceiling.
 *
 * <p>With one form chosen the file also carries <b>the answers</b>, one column per question in the
 * form's order, labelled as the form labels them today; a key the form no longer has keeps its
 * own column after them, so an old filing's answer is never dropped. Every form at once has no
 * common columns, so that file holds the list's own columns only.
 *
 * <p><b>Line groups get a sheet each</b> (2026-12-13). In the first sheet a line group is one cell,
 * «۳ ردیف», because rows of answers cannot be flattened into one column — which left the very values
 * an asset-parameter form exists to collect out of the file. Each group of the form now has its own
 * sheet, one Excel row per line: the filing's id, final time and units, the row's number, and — for
 * an {@code ASSET_PARAMETERS} group — the header asset, the parameter, the reading, its unit, the
 * verdict stamped when it was saved and why it breached; then the group's own columns. Values are
 * written as the first sheet writes them ({@link AnswerText}): a lookup by its label, an asset by its
 * code and name, a photo as «۱ پیوست». Each sheet stops at the export ceiling with the same note.
 *
 * <p>The list query never reads {@code form_data} (issue R-20); this file must, so it reads the
 * filings by id in chunks and clears the persistence context between them: a 200,000-row file does
 * not keep 200,000 entities with their jsonb in memory.
 */
@Service
@RequiredArgsConstructor
public class FormSubmissionExportService {

    private static final int CHUNK = 500;

    private final FormSubmissionService formSubmissionService;
    private final FormSubmissionRepository submissionRepository;
    private final FormDefinitionService formDefinitionService;
    private final FormFieldService formFieldService;
    private final com.hnp.backendofflinefirst.util.ReferenceLabelService labels;
    private final AppSettingsService appSettingsService;
    private final DateUtils dateUtils;

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional(readOnly = true)
    public void export(Long userId, Long formId, FormSubmissionStatus status, HttpServletResponse response)
            throws IOException {
        exportFiltered(userId, formId, com.hnp.backendofflinefirst.domain.FormSubmissionListFilter.of(status), response);
    }

    /** The list's own filter (V74), so the file holds exactly the rows the screen shows. */
    @Transactional(readOnly = true)
    public void exportFiltered(Long userId, Long formId, com.hnp.backendofflinefirst.domain.FormSubmissionListFilter filter,
                       HttpServletResponse response) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        List<FormSubmissionListRow> listed = formSubmissionService
                .pageVisibleFiltered(userId, formId, filter, PageRequest.of(0, Math.max(1, max) + 1)).getContent();

        Map<Long, String> titles = formTitles(listed);
        Set<Long> unitIds = new HashSet<>();
        listed.forEach(row -> {
            unitIds.add(row.getReporterUnitId());
            unitIds.add(row.getSubjectUnitId());
        });
        unitIds.remove(null);
        Map<Long, String> units = labels.operationalUnitLabelsFor(unitIds);

        Map<Long, Map<String, Object>> answers = formId == null ? Map.of() : answers(listed);
        LinkedHashMap<String, String> columns = formId == null ? new LinkedHashMap<>() : columns(formId, answers);

        List<String> headers = new ArrayList<>(List.of("شناسه", "فرم", "وضعیت", "ثبت‌کننده", "واحد ثبت‌کننده",
                "واحد مربوط", "ثبت نهایی", "آخرین تغییر"));
        headers.addAll(columns.values());
        List<Object[]> rows = new ArrayList<>(listed.size());
        for (FormSubmissionListRow row : listed) {
            List<Object> cells = new ArrayList<>(headers.size());
            cells.add(row.getId());
            cells.add(titles.get(row.getFormDefinitionId()));
            cells.add(FormApprovalPolicy.of(row.getApprovalPolicy()) == FormApprovalPolicy.REQUIRED
                    && row.getStatus() == FormSubmissionStatus.SUBMITTED ? "در انتظار تأیید" : statusLabel(row.getStatus()));
            cells.add(row.getReportedByName());
            cells.add(row.getReporterUnitId() == null ? "" : units.get(row.getReporterUnitId()));
            cells.add(row.getSubjectUnitId() == null ? "" : units.get(row.getSubjectUnitId()));
            cells.add(row.getSubmittedAt() == null ? "" : dateUtils.format(row.getSubmittedAt()));
            cells.add(dateUtils.format(row.getUpdatedAt()));
            Map<String, Object> data = answers.getOrDefault(row.getId(), Map.of());
            for (String key : columns.keySet()) {
                String text = AnswerText.of(data.get(key));
                cells.add(text == null ? "" : text);
            }
            rows.add(cells.toArray());
        }
        String filename = formId == null ? "form-submissions-export.xlsx" : "form-" + formId + "-submissions-export.xlsx";
        List<ReportSheet> sheets = new ArrayList<>();
        sheets.add(new ReportSheet(FIRST_SHEET, headers.toArray(String[]::new), rows));
        if (formId != null) {
            sheets.addAll(lineSheets(formId, listed, answers, units, max));
        }
        ExcelUtils.writeReport(response, filename, sheets, max, FaMessages.exportTruncated(max));
    }

    static final String FIRST_SHEET = "ارسال‌ها";

    /**
     * One sheet per line group of the form, one row per line, in the filings' order. Collection
     * stops one row past the ceiling — enough for the file to say it was cut — so a form of forty
     * lines per filing does not hold forty times the ceiling in memory.
     */
    private List<ReportSheet> lineSheets(Long formId, List<FormSubmissionListRow> listed,
                                         Map<Long, Map<String, Object>> answers, Map<Long, String> units, int max) {
        List<ReportSheet> sheets = new ArrayList<>();
        Set<String> names = new HashSet<>();
        names.add(FIRST_SHEET);
        for (FieldDefinition group : formFieldService.activeDefinitions(formId)) {
            if (!LineGroups.isLines(group.getDataType())) {
                continue;
            }
            Map<String, Object> validation = group.getValidation();
            boolean assetParameters = LineGroups.isAssetParameters(validation);
            String readingKey = LineGroups.valueKey(validation);
            String assetField = LineGroups.assetFieldKey(validation);
            List<LineGroups.Column> own = LineGroups.columns(validation).stream()
                    .filter(column -> !assetParameters || !column.key().equals(readingKey))
                    .toList();

            List<String> headers = new ArrayList<>(List.of("شناسه ارسال", "وضعیت", "ثبت نهایی", "واحد مربوط", "ردیف"));
            if (assetParameters) {
                headers.addAll(List.of("تجهیز", "پارامتر", "مقدار", "واحد اندازه‌گیری", "وضعیت قرائت", "علت"));
            }
            own.forEach(column -> headers.add(column.label() == null || column.label().isBlank()
                    ? column.key() : column.label()));

            List<Object[]> rows = new ArrayList<>();
            collect:
            for (FormSubmissionListRow filing : listed) {
                Map<String, Object> data = answers.getOrDefault(filing.getId(), Map.of());
                List<Map<String, Object>> lines = LineGroups.parseRows(data.get(group.getKey()));
                String asset = assetParameters && assetField != null ? AnswerText.of(data.get(assetField)) : null;
                int number = 0;
                for (Map<String, Object> line : lines) {
                    if (rows.size() > max) {
                        break collect;
                    }
                    List<Object> cells = new ArrayList<>(headers.size());
                    cells.add(filing.getId());
                    cells.add(statusLabel(filing.getStatus()));
                    cells.add(filing.getSubmittedAt() == null ? "" : dateUtils.format(filing.getSubmittedAt()));
                    cells.add(filing.getSubjectUnitId() == null ? "" : units.getOrDefault(filing.getSubjectUnitId(), ""));
                    cells.add(++number);
                    if (assetParameters) {
                        cells.add(text(asset));
                        cells.add(text(line.get(LineGroups.PARAMETER_LABEL) != null
                                ? line.get(LineGroups.PARAMETER_LABEL) : line.get(LineGroups.PARAMETER_KEY)));
                        cells.add(readingCell(readingKey == null ? null : line.get(readingKey)));
                        cells.add(text(line.get(LineGroups.PARAMETER_UNIT)));
                        cells.add(severityLabel(line.get(LineGroups.PARAMETER_SEVERITY)));
                        String cause = com.hnp.backendofflinefirst.domain.ReadingBreachCause.labelOf(
                                line.get(LineGroups.PARAMETER_BREACH_CAUSE) == null
                                        ? null : String.valueOf(line.get(LineGroups.PARAMETER_BREACH_CAUSE)));
                        cells.add(cause == null ? "" : cause);
                    }
                    for (LineGroups.Column column : own) {
                        cells.add(text(AnswerText.of(line.get(column.key()))));
                    }
                    rows.add(cells.toArray());
                }
            }
            sheets.add(new ReportSheet(sheetName(group, names), headers.toArray(String[]::new), rows));
        }
        return sheets;
    }

    /** A number stays a number, so the reading can be summed or charted in Excel. */
    private static Object readingCell(Object value) {
        if (value instanceof Number number) {
            return number;
        }
        String text = AnswerText.of(value);
        if (text == null) {
            return "";
        }
        try {
            return new java.math.BigDecimal(text.trim());
        } catch (NumberFormatException notANumber) {
            return text;
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    static String severityLabel(Object raw) {
        if (raw == null) {
            return "";
        }
        return switch (String.valueOf(raw)) {
            case "OK" -> "عادی";
            case "WARNING" -> "هشدار";
            case "DANGER" -> "خطر";
            default -> "";
        };
    }

    /**
     * The group's label as a sheet name: Excel refuses {@code : \ / ? * [ ]}, more than 31
     * characters and two sheets of one name, any of which would fail the whole download.
     */
    static String sheetName(FieldDefinition group, Set<String> taken) {
        String base = group.getLabel() == null || group.getLabel().isBlank() ? group.getKey() : group.getLabel();
        base = org.apache.poi.ss.util.WorkbookUtil.createSafeSheetName(base.strip(), '-');
        if (base.length() > 28) {
            base = base.substring(0, 28);
        }
        String name = base;
        for (int n = 2; taken.contains(name.toLowerCase(java.util.Locale.ROOT)) || taken.contains(name); n++) {
            name = base + " " + n;
        }
        taken.add(name);
        taken.add(name.toLowerCase(java.util.Locale.ROOT));
        return name;
    }

    /** As the list's status filter names them ({@code form-submissions.html}). */
    static String statusLabel(FormSubmissionStatus status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case DRAFT -> "پیش‌نویس";
            case SUBMITTED -> "ثبت نهایی";
            case APPROVED -> "تأییدشده";
            case VOIDED -> "ابطال‌شده";
        };
    }

    private Map<Long, String> formTitles(List<FormSubmissionListRow> rows) {
        Set<Long> ids = new LinkedHashSet<>();
        rows.forEach(row -> ids.add(row.getFormDefinitionId()));
        Map<Long, String> titles = new HashMap<>();
        if (!ids.isEmpty()) {
            for (FormDefinition def : formDefinitionService.findByIds(ids)) {
                titles.put(def.getId(), def.getTitle());
            }
        }
        return titles;
    }

    /** The answers of the listed filings, read by id in chunks; the entities do not stay behind. */
    private Map<Long, Map<String, Object>> answers(List<FormSubmissionListRow> listed) {
        List<Long> ids = listed.stream().map(FormSubmissionListRow::getId).toList();
        Map<Long, Map<String, Object>> answers = new HashMap<>(ids.size() * 2);
        for (int from = 0; from < ids.size(); from += CHUNK) {
            for (FormSubmission filing : submissionRepository.findAllById(ids.subList(from, Math.min(ids.size(), from + CHUNK)))) {
                answers.put(filing.getId(), filing.getFormData() == null ? Map.of() : new HashMap<>(filing.getFormData()));
            }
            entityManager.clear();
        }
        return answers;
    }

    /** The form's questions in its order with today's labels, then any key only an old filing has. */
    private LinkedHashMap<String, String> columns(Long formId, Map<Long, Map<String, Object>> answers) {
        LinkedHashMap<String, String> columns = new LinkedHashMap<>();
        for (FieldDefinition field : formFieldService.activeDefinitions(formId)) {
            columns.put(field.getKey(), field.getLabel() == null ? field.getKey() : field.getLabel());
        }
        Set<String> extra = new java.util.TreeSet<>();
        answers.values().forEach(data -> data.keySet().forEach(key -> {
            if (!columns.containsKey(key)) {
                extra.add(key);
            }
        }));
        extra.forEach(key -> columns.put(key, key));
        return columns;
    }
}
