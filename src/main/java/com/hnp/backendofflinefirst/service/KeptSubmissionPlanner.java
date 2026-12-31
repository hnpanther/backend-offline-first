package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.domain.StorableAnswers;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What would change on a round if a kept submission were made its main one (V79).
 *
 * <p>Read by the page that shows a supervisor the difference and by the acceptance that applies
 * it, so what was confirmed and what is written cannot differ.
 *
 * <p><b>An asset the submission left empty keeps what the round holds.</b> A tablet sends every
 * entry it has, the untouched ones included, so an empty one says «not walked by this person» and
 * never «remove that reading». A {@linkplain LogSheetVoidSubmission#isDisplaced() displaced} copy is
 * the opposite: it was the round's own state, taken whole, and accepting it again puts back
 * exactly that, empty assets included.
 */
@Service
@RequiredArgsConstructor
public class KeptSubmissionPlanner {

    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final LogSheetFieldService sheetFieldService;
    private final LookupAnswerService lookupAnswerService;
    private final RoundAnswerWriter roundAnswerWriter;

    /**
     * One asset whose reading would change.
     *
     * @param element what the submission holds for it: {@code createdAt}, {@code updatedAt},
     *                {@code entrySource} and, on a displaced copy, {@code filledByUserId}
     * @param problem why it cannot be accepted — a value the round's own schema refuses — or null
     */
    public record AssetChange(LogSheetEntry entry, List<FieldDefinition> fields, Map<String, Object> element,
                              Map<String, Object> next, String problem) {
    }

    /** The round's own answers, which change as one unit; {@code problem} as above. */
    public record RoundChange(Map<String, Object> next, String problem) {
    }

    /** @param round null when the round's own answers would not change */
    public record Plan(List<AssetChange> assets, RoundChange round) {
        public boolean isEmpty() {
            return assets.isEmpty() && round == null;
        }
    }

    public Plan plan(LogSheet sheet, List<LogSheetEntry> entries, LogSheetVoidSubmission submission) {
        Map<Long, LogSheetEntry> byAsset = entries.stream()
                .filter(entry -> entry.getAssetId() != null)
                .collect(Collectors.toMap(LogSheetEntry::getAssetId, Function.identity(), (a, b) -> a));
        List<FieldDefinition> shared = fieldDefinitionsService.resolveForEntries(sheet, entries);

        List<AssetChange> assets = new ArrayList<>();
        for (Map<String, Object> element : submission.getPayload() == null
                ? List.<Map<String, Object>>of() : submission.getPayload()) {
            LogSheetEntry entry = byAsset.get(KeptPayload.longOf(element.get(KeptPayload.ASSET_ID)));
            if (entry == null) {
                continue;
            }
            AssetChange change = assetChange(sheet, submission, entry, element,
                    LogSheetFieldDefinitionsService.fieldsForEntry(sheet, entry, shared));
            if (change != null) {
                assets.add(change);
            }
        }
        return new Plan(List.copyOf(assets), roundChange(sheet, submission));
    }

    /**
     * What this submission holds for one asset of the round, where it differs from the reading that
     * stands. Null when it holds nothing for it, or the same.
     */
    public AssetChange changeOf(LogSheet sheet, LogSheetVoidSubmission submission, LogSheetEntry entry,
                                List<FieldDefinition> fields) {
        if (submission.getPayload() == null || entry.getAssetId() == null) {
            return null;
        }
        return submission.getPayload().stream()
                .filter(element -> entry.getAssetId().equals(KeptPayload.longOf(element.get(KeptPayload.ASSET_ID))))
                .findFirst().map(element -> assetChange(sheet, submission, entry, element, fields)).orElse(null);
    }

    private AssetChange assetChange(LogSheet sheet, LogSheetVoidSubmission submission, LogSheetEntry entry,
                                    Map<String, Object> element, List<FieldDefinition> fields) {
        Map<String, Object> sent = KeptPayload.formData(element);
        if (submission.isDisplaced()) {
            return sameAnswers(entry.getFormData(), sent) ? null
                    : new AssetChange(entry, fields, element, sent == null ? new LinkedHashMap<>() : sent, null);
        }
        if (!FormDataValidationSupport.hasMeaningfulFormData(sent)) {
            return null;
        }
        String problem = FormDataValidationSupport.formatIssues(entry.getAssetId(), entry.getAssetName(), null,
                FormDataValidationSupport.validatePartialEntry(sent, fields));
        if (problem != null) {
            return new AssetChange(entry, fields, element, sent, problem);
        }
        // The signer is the person who sent it, at the time the server received it: neither is
        // taken from the payload, and neither becomes the supervisor who accepts it.
        Map<String, Object> next = SignatureValues.stamp(
                lookupAnswerService.stamp(StorableAnswers.of(sent, fields), entry.getFormData(), fields),
                entry.getFormData(), fields, submission.getSubmittedByUserId(), submission.getSyncedAt());
        return !FormDataValidationSupport.hasMeaningfulFormData(next) || sameAnswers(entry.getFormData(), next)
                ? null : new AssetChange(entry, fields, element, next, null);
    }

    private RoundChange roundChange(LogSheet sheet, LogSheetVoidSubmission submission) {
        Map<String, Object> sent = submission.getSheetFormData();
        if (submission.isDisplaced()) {
            return sameAnswers(sheet.getSheetFormData(), sent) ? null : new RoundChange(sent, null);
        }
        if (!FormDataValidationSupport.hasMeaningfulFormData(sent)) {
            return null;
        }
        String problem = sheetFieldService.partialValidationMessage(sheetFieldService.resolveForSheet(sheet), sent);
        if (problem != null) {
            return new RoundChange(sent, problem);
        }
        Map<String, Object> next = roundAnswerWriter.preview(sheet, sent, KeptPayload.roundAuthor(submission));
        return next == null || sameAnswers(sheet.getSheetFormData(), next) ? null : new RoundChange(next, null);
    }

    private static boolean sameAnswers(Map<String, Object> left, Map<String, Object> right) {
        return Objects.equals(left == null ? Map.of() : left, right == null ? Map.of() : right);
    }
}
