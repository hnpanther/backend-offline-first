package com.hnp.backendofflinefirst.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * The wire shapes of {@code /api/form-verifications} (V74). Additive, and read by the PWA's
 * verification page only. Every time is epoch milliseconds on the server's clock.
 */
public final class FormVerificationDtos {

    private FormVerificationDtos() {
    }

    /** One form the caller may look numbers up in, and how. */
    public record Profile(Long formId, String formTitle, String numberMode, List<String> methods,
                          boolean recordsUse) {
    }

    public record LookupRequest(String number, String method, Long formId) {
    }

    /** One answer the profile shows a verifier: its label and its text. */
    public record Answer(String key, String label, String value) {
    }

    /**
     * A recorded use, as the verifier and the panel see it. {@code values} are its stage's answers
     * as text, in the order of the fields it was given (V75); {@code photoIds} the photographs it
     * claimed, which the panel shows and the tablet only counts.
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Use(Long id, String actionLabel, Long usedAt, String usedByName, String note,
                      List<Answer> values, List<String> photoIds) {
    }

    /** One field a stage asks for (V75). {@code options} only for {@code select}. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record StageFieldView(String key, String label, String type, boolean required, List<String> options) {
    }

    /**
     * A stage of the form, as this filing stands (V75). {@code available} false says why in
     * {@code reason} — already recorded, or waiting for an earlier stage — so the tablet can show
     * what comes next instead of an action it would refuse.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StageView(String label, boolean available, String reason, boolean once, String requires,
                            boolean closes, List<StageFieldView> fields) {
    }

    /** A form a number matched in, when it matched in more than one. */
    public record Candidate(Long formId, String formTitle) {
    }

    /**
     * The answer to one lookup. Only {@code VALID} and {@code NOT_YET_VALID} carry answers and
     * uses; every other verdict carries at most the number, the form and, for {@code EXPIRED},
     * its end. {@code submissionId} is present only where a use may follow.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LookupResult(Long checkId, String verdict, String verdictLabel, Long checkedAt,
                               Long formId, String formTitle, Long submissionId, String number,
                               String unitLabel, String reportedByName, String approvedByName,
                               Long approvedAt, Long validFrom, Long validUntil,
                               List<Answer> answers, List<Use> uses, Long usesTotal,
                               List<String> useActions, List<Candidate> candidates,
                               List<StageView> stages, Long closedAt) {
    }

    /**
     * {@code values} are the stage's answers by field key (V75): a date and time as epoch
     * milliseconds, a photo field as the ids the tablet uploaded for this lookup.
     */
    public record UseRequest(Long submissionId, Long checkId, String action, String note,
                             String clientActionId, Map<String, Object> values) {
    }

    /** A stage photograph stored for one lookup, not yet claimed by a use (V75). */
    public record StageFile(String id, String stage, String fieldKey, Long sizeBytes, Integer width, Integer height) {
    }

    /**
     * {@code recorded} false means the filing is not valid any more: {@code verdict} says why, and
     * nothing was written. {@code duplicate} is a retry of a use already recorded. {@code stages}
     * are the form's stages as the filing now stands (V75), judged under the same lock, so the
     * tablet offers the next step without a second lookup; absent once nothing more can be recorded.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UseResult(boolean recorded, boolean duplicate, String verdict, String verdictLabel,
                            Use use, List<Use> uses, Long usesTotal, List<StageView> stages) {
    }
}
