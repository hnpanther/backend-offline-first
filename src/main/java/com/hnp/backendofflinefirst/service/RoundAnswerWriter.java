package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.CalculatedValues;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writes the round's own answers ({@code log_sheets.sheet_form_data}), keeping whatever they
 * replace. The only writer: the panel, a tablet and the acceptance of a kept submission differ in
 * who is acting and which surface is stamped, and a second copy of these rules would be the place
 * one of them quietly stopped recording history.
 *
 * <h2>Three rules, each of which has cost this codebase a defect elsewhere</h2>
 *
 * <p><b>Null is "not submitted", not "cleared".</b> The per-asset dialog saves one asset and must
 * leave the round-level answers exactly where they were; so must a save that only carries notes.
 *
 * <p><b>No answers is one value, not two.</b> An empty map and null both mean "nobody has
 * answered", so the column is normalised to null. Without that, submitting an untouched empty
 * form would compare unequal to the stored null, write a revision of nothing and move authorship
 * to whoever pressed save.
 *
 * <p><b>Authorship moves only when the answers do</b> (AGENTS.md #20), and the history row hangs
 * off that same decision.
 */
@Service
@RequiredArgsConstructor
public class RoundAnswerWriter {

    private final LogSheetFieldService sheetFieldService;
    private final LookupAnswerService lookupAnswerService;
    private final AssetAnswerService assetAnswerService;
    private final SignatureVerificationService signatureVerificationService;
    private final LogSheetRevisionService sheetRevisionService;
    private final InstructionBlockService instructionBlocks;

    /** Whose answers these are, when they were given, and on which surface (MOBILE / WEB). */
    public record Author(Long userId, Long at, String source) {
    }

    /**
     * Applies answers a client sent.
     *
     * <p>A caller that writes a request's readings too applies those first: a round-level
     * signature may cover every asset's readings, and they are read here only when such a
     * signature is actually being stamped.
     *
     * @param author      the person who gave the answers
     * @param actorUserId the person whose action replaces what stood here before
     * @return true when the sheet was modified and needs saving
     */
    public boolean apply(LogSheet sheet, Map<String, Object> submitted, Author author,
                         Long actorUserId, ActionSource source, long now) {
        if (submitted == null) {
            return false;
        }
        List<FieldDefinition> questions = sheetFieldService.resolveForSheet(sheet);
        if (questions.isEmpty()) {
            // This round has no form of its own. `retainKnownKeys` would answer the same
            // thing — an empty schema allows no keys — but returning here also keeps a sheet
            // that never had questions from being marked edited by a request that invented them.
            return false;
        }
        return replace(sheet, toStore(sheet, submitted, questions, author), questions, author, actorUserId, source, now);
    }

    /** What {@link #apply} would store for these answers; {@code null} when it would store nothing. */
    public Map<String, Object> preview(LogSheet sheet, Map<String, Object> submitted, Author author) {
        List<FieldDefinition> questions = sheetFieldService.resolveForSheet(sheet);
        return submitted == null || questions.isEmpty()
                ? null : emptyToNull(toStore(sheet, submitted, questions, author));
    }

    private Map<String, Object> toStore(LogSheet sheet, Map<String, Object> submitted,
                                        List<FieldDefinition> questions, Author author) {
        Map<String, Object> stored = emptyToNull(sheet.getSheetFormData());
        Map<String, Object> stamped = lookupAnswerService.stamp(
                CalculatedValues.stamp(sheetFieldService.storable(questions, submitted), questions),
                stored, questions);
        stamped = assetAnswerService.stamp(stamped, stored, questions);
        return SignatureValues.stamp(
                stamped, stored, questions, author.userId(), author.at(),
                () -> signatureVerificationService.roundAnswers(sheet));
    }

    /**
     * Puts back answers this server stored before, exactly as they were — their signatures and
     * list verdicts are its own and are not made again.
     */
    public boolean restore(LogSheet sheet, Map<String, Object> values, Author author,
                           Long actorUserId, ActionSource source, long now) {
        return replace(sheet, values, sheetFieldService.resolveForSheet(sheet), author, actorUserId, source, now);
    }

    private boolean replace(LogSheet sheet, Map<String, Object> values, List<FieldDefinition> questions,
                            Author author, Long actorUserId, ActionSource source, long now) {
        Map<String, Object> next = emptyToNull(values);
        if (Objects.equals(emptyToNull(sheet.getSheetFormData()), next)) {
            return false;
        }
        // Before the mutation, while the sheet still holds what is about to be lost.
        sheetRevisionService.recordSupersededAnswers(sheet, actorUserId, source, now);
        freezeOwnQuestionsIfCustom(sheet, questions);
        sheet.setSheetFormData(next);
        sheet.setSheetFormFilledByUserId(author.userId());
        sheet.setSheetFormUpdatedAt(author.at());
        sheet.setSheetFormSource(author.source());
        return true;
    }

    /**
     * A <b>custom</b> sheet freezes its own questions the first time one is answered.
     *
     * <p>A template-raised round freezes at generation and never reaches this: it already has a
     * snapshot, and re-writing one would be the bug the snapshot exists to prevent. A custom
     * sheet cannot freeze that early, because it is created before its questions are written
     * onto it — so it resolves them live, stays editable while nobody has answered, and becomes
     * fixed at the moment the first answer makes the wording matter.
     *
     * <p>Frozen from {@code resolved} — the very list this submission was validated against —
     * rather than re-read from the table. Re-reading would open a window in which the accepted
     * keys and the stored description came from two different reads of an editable list.
     */
    private void freezeOwnQuestionsIfCustom(LogSheet sheet, List<FieldDefinition> resolved) {
        if (sheet.getTemplateId() != null || sheet.getSheetFieldDefinitionsSnapshot() != null) {
            return;
        }
        List<FieldDefinitionSnapshot> frozen = sheetFieldService.freeze(resolved);
        if (!frozen.isEmpty()) {
            sheet.setSheetFieldDefinitionsSnapshot(frozen);
            instructionBlocks.freezeQuestionsOnto(sheet, frozen);
        }
    }

    private static Map<String, Object> emptyToNull(Map<String, Object> values) {
        return values == null || values.isEmpty() ? null : values;
    }
}
