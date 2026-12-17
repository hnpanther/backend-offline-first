package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.CalculatedValues;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.util.FormDataViewHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Turns a voided offline submission's raw JSON payload into displayable rows.
 *
 * <p>The payload is a snapshot of what the operator's device sent, written by
 * {@code LogSheetService.entriesToPayload} as {@code assetId / assetName / formData /
 * createdAt / updatedAt}. It is deliberately NOT re-read from {@code log_sheet_entries}:
 * those hold the authoritative state that superseded this submission, so showing them
 * would defeat the whole point of the page.
 */
@Service
@RequiredArgsConstructor
public class LogSheetVoidSubmissionViewService {

    private final LogSheetRepository logSheetRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final FormDataViewHelper formDataViewHelper;
    private final AttachmentService attachmentService;
    /** The round's own questions — resolved by the one rule every client uses (AGENTS.md #177). */
    private final LogSheetFieldService sheetFieldService;

    /** One payload entry, resolved for display. */
    public record VoidedEntryRow(Long assetId,
                                 String assetCode,
                                 String assetName,
                                 Long updatedAt,
                                 List<FormDataViewHelper.FormFieldRow> fields) {

        /**
         * Whether this asset actually carries a reading.
         *
         * <p>Having <em>rows</em> is not the same as having <em>data</em>: a card whose every
         * parameter renders «ثبت نشده» would otherwise be filed under "دارای داده", which is
         * precisely the distinction the with/without-data filter exists to make. A multiselect
         * submitted with nothing chosen is the case that exposed it.
         */
        public boolean hasData() {
            return fields.stream().anyMatch(f -> !f.isEmpty());
        }
    }

    public List<VoidedEntryRow> toRows(LogSheetVoidSubmission submission) {
        List<Map<String, Object>> payload = submission.getPayload();
        if (payload == null || payload.isEmpty()) {
            return List.of();
        }
        LogSheet sheet = logSheetRepository.findById(submission.getLogSheetId()).orElse(null);

        // Attachments belong to the sheet, not to the submission, so a voided payload's photos
        // are still resolvable — which is exactly what makes comparing the two versions useful.
        Map<String, Attachment> attachmentsById =
                attachmentService.findForLogSheet(submission.getLogSheetId()).stream()
                        .collect(Collectors.toMap(Attachment::getId, a -> a, (a, b) -> a,
                                LinkedHashMap::new));

        Set<Long> assetIds = payload.stream()
                .map(m -> asLong(m.get("assetId")))
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, AssetEntry> assetsById = assetIds.isEmpty()
                ? Map.of()
                : assetEntryRepository.findAllById(assetIds).stream()
                        .collect(Collectors.toMap(AssetEntry::getId, a -> a));

        List<VoidedEntryRow> rows = new ArrayList<>();
        for (Map<String, Object> item : payload) {
            Long assetId = asLong(item.get("assetId"));
            AssetEntry asset = assetId != null ? assetsById.get(assetId) : null;
            // Labels come from the class the asset belongs to; fall back to the sheet-wide
            // snapshot when the asset itself is gone (hard-deleted or never known here).
            List<FieldDefinition> defs = sheet != null && sheet.getEntrySchema() != null
                    ? fieldDefinitionsService.resolveForAsset(sheet, null, assetId) : resolveDefs(sheet, asset);
            rows.add(new VoidedEntryRow(
                    assetId,
                    asset != null ? asset.getAssetCode() : null,
                    asset != null ? asset.getAssetName() : stringOf(item.get("assetName")),
                    asLong(item.get("updatedAt")),
                    formDataViewHelper.rows(calculatedFromSent(item.get("formData"), defs), defs, attachmentsById)));
        }
        return rows;
    }

    /**
     * The round's own answers the refused submission carried, resolved for display — empty when
     * it carried none.
     *
     * <p>Labelled by {@link LogSheetFieldService#resolveForSheet}: the sheet's frozen questions when
     * it has them, the live list otherwise — exactly what the fill page and the tablet show, so a
     * reviewer reads the same wording the operator answered. Media resolves from the sheet's
     * attachments like the per-asset rows above: a round-level photo is the sheet's too.
     *
     * <p>Rendered from what was <em>sent</em>, like every row on this page: a key the operator
     * never answered is absent from a device's answers, and inventing a «ثبت نشده» row for it would
     * describe the sheet's questions rather than the submission.
     */
    public List<FormDataViewHelper.FormFieldRow> roundAnswers(LogSheetVoidSubmission submission) {
        Map<String, Object> answers = submission.getSheetFormData();
        if (answers == null || answers.isEmpty()) {
            return List.of();
        }
        LogSheet sheet = logSheetRepository.findById(submission.getLogSheetId()).orElse(null);
        List<FieldDefinition> questions = sheet != null ? sheetFieldService.resolveForSheet(sheet) : List.of();
        Map<String, Attachment> attachmentsById =
                attachmentService.findForLogSheet(submission.getLogSheetId()).stream()
                        .collect(Collectors.toMap(Attachment::getId, a -> a, (a, b) -> a,
                                LinkedHashMap::new));
        return formDataViewHelper.rows(CalculatedValues.stamp(answers, questions), questions, attachmentsById);
    }

    /**
     * What was sent, with every calculated field recomputed from the operands it carried (roadmap
     * §64). The payload is kept as the device sent it, and a device's value under a calculated
     * key is never the value: shown raw, a reviewer would read an operator's or an old build's
     * text as the server's arithmetic. Display only — the stored payload is not changed.
     */
    @SuppressWarnings("unchecked")
    private static Object calculatedFromSent(Object formData, List<FieldDefinition> defs) {
        return formData instanceof Map<?, ?> map
                ? CalculatedValues.stamp((Map<String, Object>) map, defs)
                : formData;
    }

    private List<FieldDefinition> resolveDefs(LogSheet sheet, AssetEntry asset) {
        if (sheet == null) {
            return List.of();
        }
        if (asset != null && asset.getClassId() != null) {
            // The asset's own frozen bands, not its class's — a voided submission is read to
            // judge what the operator recorded, against the thresholds that were in force.
            return fieldDefinitionsService.resolveForAsset(sheet, asset.getClassId(), asset.getId());
        }
        return fieldDefinitionsService.resolve(sheet);
    }

    private static Long asLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String stringOf(Object v) {
        return v != null ? String.valueOf(v) : null;
    }
}
