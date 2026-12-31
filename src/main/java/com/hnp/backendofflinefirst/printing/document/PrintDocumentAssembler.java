package com.hnp.backendofflinefirst.printing.document;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseText;
import com.hnp.backendofflinefirst.excuse.repository.LogSheetExcuseRepository;
import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.RoundLayout;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.service.RejectedReadings;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.AssetSheet;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Fact;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Item;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.service.AttachmentService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.LogSheetFieldDefinitionsService;
import com.hnp.backendofflinefirst.service.LogSheetFieldService;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.FormSubmissionViewHelper;
import com.hnp.backendofflinefirst.util.LogSheetViewHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns a filing or a log sheet into a {@link PrintDocument}: the questions, labels, units and bands
 * the record froze, never today's definitions. The caller has already checked that the viewer may open
 * the record; nothing here widens or repeats that check.
 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PrintDocumentAssembler {

    private final LogSheetExcuseRepository excuses;
    private final AnswerAssembler answers;
    private final FormFieldService formFields;
    private final LogSheetFieldService sheetFields;
    private final LogSheetFieldDefinitionsService entryFields;
    private final LogSheetEntryRepository entryRepository;
    private final RejectedReadings rejectedReadings;
    private final AssetEntryRepository assetRepository;
    private final AttachmentRepository attachmentRepository;
    private final AttachmentService attachmentService;
    private final ReferenceLabelService labels;
    private final FormSubmissionViewHelper filingView;
    private final LogSheetViewHelper roundView;
    private final DateUtils dates;

    // ------------------------------------------------------------------ filing

    public PrintDocument filing(FormSubmission filing, FormDefinition form) {
        List<FieldDefinition> fields = formFields.resolveForSubmission(filing);
        var source = new AnswerAssembler.Source(filing.getFormData(), fields,
                byId(attachmentRepository.findByFormSubmissionIdOrderByUploadedAtAsc(filing.getId())), null, Map.of());
        String status = filingView.statusLabelOf(filing.getStatus(), filing.getApprovalPolicy());

        Map<String, Fact> facts = new LinkedHashMap<>();
        facts.put("form.title", new Fact("عنوان", form.getTitle()));
        facts.put("form.id", new Fact("شماره ثبت", String.valueOf(filing.getId())));
        facts.put("form.number", new Fact("شماره سند", filing.getVerificationNumber()));
        facts.put("form.status", new Fact("وضعیت", status));
        facts.put("form.unit", new Fact("واحد ثبت‌کننده", labels.operationalUnitCodeAndName(filing.getReporterUnitId())));
        facts.put("form.reporter", new Fact("ثبت‌کننده", filing.getReportedByName()));
        facts.put("form.submittedAt", new Fact("زمان ثبت نهایی", dates.format(filing.getSubmittedAt())));
        facts.put("form.approver", new Fact("تأییدکننده", person(filing.getApprovedByUserId())));
        facts.put("form.approvedAt", new Fact("زمان تأیید", dates.format(filing.getApprovedAt())));
        facts.put("form.validFrom", new Fact("اعتبار از", dates.format(filing.getVerificationValidFrom())));
        facts.put("form.validUntil", new Fact("اعتبار تا", dates.format(filing.getVerificationValidUntil())));
        facts.put("form.code", new Fact("کد فرم", form.getCode()));
        facts.put("form.lastEditor", new Fact("آخرین ذخیره‌کننده", filing.getLastSavedByName()));
        facts.put("form.createdAt", new Fact("زمان ایجاد", dates.format(filing.getCreatedAt())));

        boolean awaiting = filing.getStatus() == FormSubmissionStatus.SUBMITTED
                && FormApprovalPolicy.ofSubmission(filing) == FormApprovalPolicy.REQUIRED;
        String notice = awaiting || filing.getStatus() == FormSubmissionStatus.DRAFT
                || filing.getStatus() == FormSubmissionStatus.VOIDED ? status : null;
        return new PrintDocument(false, filing.getId(), form.getTitle(), status, notice, facts,
                items(fields, filing.getLayoutSnapshot(), source), List.of());
    }

    // ------------------------------------------------------------------ round

    public PrintDocument round(LogSheet sheet) {
        // In the order the round was issued: a printed page must not change its rows between two prints.
        List<LogSheetEntry> entries = entryRepository.findByLogSheetId(sheet.getId()).stream()
                .sorted(java.util.Comparator.comparing(LogSheetEntry::getId)).toList();
        Map<String, Attachment> files = byId(attachmentService.findForLogSheet(sheet.getId()));
        RoundLayout layout = sheet.getLayoutSnapshot();
        List<FieldDefinition> questions = sheetFields.resolveForSheet(sheet);
        List<Item> items = items(questions, layout == null ? null : layout.getQuestions(),
                new AnswerAssembler.Source(sheet.getSheetFormData(), questions, files, sheet.getId(), Map.of()));
        List<AssetSheet> assets = assets(sheet, entries, files, layout);

        String status = roundView.statusLabel(sheet.getStatus());
        String title = sheet.getTemplateName() == null || sheet.getTemplateName().isBlank()
                ? "لاگ‌شیت " + sheet.getId() : sheet.getTemplateName();
        Map<String, Fact> facts = new LinkedHashMap<>();
        facts.put("round.title", new Fact("عنوان", title));
        facts.put("round.id", new Fact("شماره لاگ‌شیت", String.valueOf(sheet.getId())));
        facts.put("round.status", new Fact("وضعیت", status));
        facts.put("round.unit", new Fact("واحد مسئول", labels.operationalUnitCodeAndName(sheet.getOperationalUnitId())));
        facts.put("round.category", new Fact("دسته", sheet.getCategoryName()));
        facts.put("round.scope", new Fact("محدوده", labels.formatScopeSummary(sheet.getScopeSummary())));
        facts.put("round.operator", new Fact("انجام‌دهنده", operator(sheet)));
        facts.put("round.assignee", new Fact("مسئول انجام", person(sheet.getAssigneeUserId())));
        facts.put("round.dueAt", new Fact("مهلت", dates.format(sheet.getDueAt())));
        facts.put("round.startedAt", new Fact("زمان شروع", dates.format(sheet.getStartedAt())));
        facts.put("round.completedAt", new Fact("زمان تکمیل", dates.format(sheet.getCompletedAt())));
        facts.put("round.approver", new Fact("تأییدکننده", person(sheet.getApprovedByUserId())));
        facts.put("round.approvedAt", new Fact("زمان تأیید", dates.format(sheet.getApprovedAt())));
        facts.put("round.assetCount", new Fact("تعداد تجهیز", assets.isEmpty() ? "" : String.valueOf(assets.size())));
        facts.put("round.readCount", new Fact("تجهیز ثبت‌شده", assets.isEmpty() ? ""
                : String.valueOf(assets.stream().filter(AssetSheet::read).count())));
        facts.put("round.excuse", new Fact("عذر", excuse(sheet)));
        facts.put("round.notes", new Fact("یادداشت", sheet.getNotes()));

        boolean finished = sheet.getStatus() == LogSheetStatus.SUBMITTED || sheet.getStatus() == LogSheetStatus.APPROVED;
        String notice = finished ? null
                : sheet.getStatus() == LogSheetStatus.VOIDED || sheet.getStatus() == LogSheetStatus.CANCELLED
                || sheet.getStatus() == LogSheetStatus.EXPIRED ? status : "تکمیل‌نشده";
        return new PrintDocument(true, sheet.getId(), title, status, notice, facts, items, assets);
    }

    /** «ناتمام، در انتظار سرپرست: شرایط جوی؛ …» — a round finished in part must say so on paper (V79). */
    private String excuse(LogSheet sheet) {
        return excuses.findFirstByLogSheetIdAndStateNot(sheet.getId(), ExcuseState.WITHDRAWN)
                .map(e -> roundView.excuseLabel(e.getKind(), e.getState()) + ": " + new ExcuseText(e.getReason(), e.getComment()).line())
                .orElse("");
    }

    private List<AssetSheet> assets(LogSheet sheet, List<LogSheetEntry> entries, Map<String, Attachment> files,
                                    RoundLayout layout) {
        if (entries.isEmpty()) {
            return List.of();
        }
        Map<Long, List<FieldDefinition>> fields = entryFields.groupByAsset(sheet, entries);
        Map<Long, String> classes = labels.assetClassLabelsFor(ids(entries, LogSheetEntry::getClassId));
        Map<Long, String> people = labels.userDisplayNamesFor(ids(entries, LogSheetEntry::getFilledByUserId));
        Map<Long, String> codes = assetRepository.findAllById(ids(entries, LogSheetEntry::getAssetId)).stream()
                .filter(asset -> asset.getAssetCode() != null)
                .collect(Collectors.toMap(AssetEntry::getId, AssetEntry::getAssetCode, (a, b) -> a));
        java.util.Set<Long> rejected = rejectedReadings.of(sheet.getId(), entries).keySet();
        List<AssetSheet> sheets = new ArrayList<>(entries.size());
        for (LogSheetEntry entry : entries) {
            List<FieldDefinition> own = fields.getOrDefault(entry.getAssetId(), List.of());
            var source = new AnswerAssembler.Source(entry.getFormData(), own, files, sheet.getId(), entry.getBreachCauses());
            List<Item> items = items(own, layout == null ? null : layout.forAsset(entry.getClassId(), entry.getAssetId()), source);
            boolean read = items.stream().anyMatch(item -> item.answer() != null && !item.answer().blank());
            sheets.add(new AssetSheet(entry.getAssetId(), Objects.toString(entry.getAssetName(), ""),
                    codes.getOrDefault(entry.getAssetId(), ""), Objects.toString(entry.getSubFunctionTag(), ""),
                    entry.getClassId(), entry.getClassId() == null ? "" : classes.getOrDefault(entry.getClassId(), ""),
                    read, AnswerAssembler.toneOfSeverity(entry.getMaxSeverity()),
                    entry.getFilledByUserId() == null ? "" : people.getOrDefault(entry.getFilledByUserId(), ""), items,
                    rejected.contains(entry.getId())));
        }
        return sheets;
    }

    /** The questions in their order, the read-only texts where the fill page shows them, then any orphan answer. */
    private List<Item> items(List<FieldDefinition> fields, List<FormLayout.Item> layout, AnswerAssembler.Source source) {
        List<Item> items = new ArrayList<>();
        Set<String> known = new LinkedHashSet<>();
        for (FormLayout.FillRow row : FormLayout.rows(fields, layout)) {
            if (row.isInstruction()) {
                items.add(Item.note(row.getBody()));
            } else {
                known.add(row.getField().getKey());
                items.add(Item.answer(answers.answer(row.getField(), source)));
            }
        }
        // An answer whose question is gone from the definition is still part of the record, and the
        // record's page shows it (docs/roadmap.md §5); a printed copy that left it out would be short.
        for (String key : source.data().keySet()) {
            if (known.stream().noneMatch(key::equalsIgnoreCase)) {
                FieldDefinition orphan = new FieldDefinition();
                orphan.setKey(key);
                orphan.setLabel(key);
                var answer = answers.answer(orphan, source);
                if (!answer.blank()) {
                    items.add(Item.answer(answer));
                }
            }
        }
        return items;
    }

    private String operator(LogSheet sheet) {
        if (sheet.getOperatorName() != null && !sheet.getOperatorName().isBlank()) {
            return sheet.getOperatorName();
        }
        return person(sheet.getCompletedByUserId());
    }

    private String person(Long userId) {
        return userId == null ? "" : labels.userDisplayName(userId);
    }

    private static List<Long> ids(List<LogSheetEntry> entries, Function<LogSheetEntry, Long> of) {
        return entries.stream().map(of).filter(Objects::nonNull).distinct().toList();
    }

    private static Map<String, Attachment> byId(Collection<Attachment> files) {
        return files.stream().collect(Collectors.toMap(Attachment::getId, file -> file, (a, b) -> a, LinkedHashMap::new));
    }
}
