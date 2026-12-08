package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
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
        int max = appSettingsService.getExcelExportMaxRows();
        List<FormSubmissionListRow> listed = formSubmissionService
                .pageVisible(userId, formId, status, PageRequest.of(0, Math.max(1, max) + 1)).getContent();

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
            cells.add(statusLabel(row.getStatus()));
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
        ExcelUtils.writeReport(response, filename,
                List.of(new ReportSheet("ارسال‌ها", headers.toArray(String[]::new), rows)),
                max, FaMessages.exportTruncated(max));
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
