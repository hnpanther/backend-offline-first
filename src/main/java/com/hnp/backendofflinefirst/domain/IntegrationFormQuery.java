package com.hnp.backendofflinefirst.domain;

import java.time.ZoneId;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import lombok.Builder;

/**
 * One parsed request to {@code GET /integration/v1/form-submissions} (V68).
 *
 * <p>The same rules as {@link IntegrationLogSheetQuery} wherever a parameter means the same thing —
 * the same date formats, the same half-open range, the same comma-separated lists, the same
 * refusal of zero and negative ids, the same page limits — through the same helpers, so the two
 * halves of the API cannot drift apart on what {@code from=2026-08-01} means.
 *
 * @param fromEpochMillis start of the window, inclusive
 * @param toEpochMillis   end of the window, exclusive
 * @param window          which timestamp the window is on
 * @param statuses        the finished statuses asked for; never {@code DRAFT}
 * @param formIds         forms by id, or null for every form
 * @param formCodes       forms by code, lower-cased, or null for every form
 * @param unitIds         filing units, or null for every unit
 * @param assetIds        assets an answer must name, or null for no asset condition
 * @param afterId         ids up to this one are left out at the instant {@code fromEpochMillis}; {@link IntegrationCursor#NO_ID}
 *                        for a list read from its start
 * @param page            zero-based page index
 * @param size            rows per page, already clamped
 */
public record IntegrationFormQuery(
        long fromEpochMillis,
        long toEpochMillis,
        Window window,
        Set<FormSubmissionStatus> statuses,
        Set<Long> formIds,
        Set<String> formCodes,
        Set<Long> unitIds,
        Set<Long> assetIds,
        long afterId,
        int page,
        int size) {

    /** A form code is at most this long — the column's width. */
    public static final int MAX_FORM_CODE_LENGTH = 100;

    /** Every status this API publishes. A draft is somebody's unfinished work and never leaves. */
    public static final Set<FormSubmissionStatus> EXPOSABLE_STATUSES =
            Set.copyOf(EnumSet.of(FormSubmissionStatus.SUBMITTED, FormSubmissionStatus.APPROVED,
                    FormSubmissionStatus.VOIDED));

    /**
     * What a caller who names no status receives: the filings that stand — submitted and approved.
     * The same choice as the log-sheet list, for the same reason: approval is a review on top of a
     * submission, not a different outcome, and a voided filing has to be asked for.
     */
    public static final Set<FormSubmissionStatus> DEFAULT_STATUSES =
            Set.copyOf(EnumSet.of(FormSubmissionStatus.SUBMITTED, FormSubmissionStatus.APPROVED));

    /**
     * Which timestamp the window is on.
     *
     * <p>{@link #SUBMITTED} (the default) is when the filing was last finally submitted. A filing
     * reopened for correction and submitted again moves to its new time, so a window pulled
     * yesterday does not hold it any more. {@link #UPDATED} is the last change of any kind —
     * a resubmission, an approval, a void — and is what an incremental pull keys on: «everything
     * that changed since my last pull» is exactly {@code window=UPDATED&from=<last pull>}.
     */
    public enum Window {
        SUBMITTED("submitted_at"),
        UPDATED("updated_at");

        private final String column;

        Window(String column) {
            this.column = column;
        }

        /**
         * The column the window and the order read. From this closed list only — the one part of
         * the list query that is not a bound parameter, and safe only because of that.
         */
        public String column() {
            return column;
        }

        static Window parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return SUBMITTED;
            }
            for (Window option : values()) {
                if (option.name().equalsIgnoreCase(raw.trim())) {
                    return option;
                }
            }
            throw new IllegalArgumentException("Unsupported window '" + raw.trim()
                    + "'. Allowed values are [SUBMITTED, UPDATED].");
        }
    }

    /** The raw query string, before anything is interpreted — named, for the reason given on {@link IntegrationLogSheetQuery.Params}. */
    @Builder
    public record Params(
            String from,
            String to,
            String window,
            String statuses,
            String formId,
            String formCode,
            String unitId,
            String assetId,
            String after,
            Integer page,
            Integer size) {
    }

    public static IntegrationFormQuery parse(Params raw, ZoneId zone, IntegrationLogSheetQuery.PageLimits limits) {
        long fromMillis = IntegrationLogSheetQuery.parseInstant(raw.from(), "from", zone);
        long toMillis = IntegrationLogSheetQuery.parseInstant(raw.to(), "to", zone);
        if (fromMillis >= toMillis) {
            throw new IllegalArgumentException(
                    "'from' must be strictly before 'to'. The range is half-open: [from, to).");
        }
        Window window = Window.parse(raw.window());
        IntegrationCursor after = IntegrationCursor.parse(raw.after(), window, raw.page(), fromMillis, toMillis);
        return new IntegrationFormQuery(
                after == null ? fromMillis : after.instant(),
                toMillis,
                window,
                parseStatuses(raw.statuses()),
                IntegrationLogSheetQuery.parseIds(raw.formId(), "formId"),
                parseFormCodes(raw.formCode()),
                IntegrationLogSheetQuery.parseIds(raw.unitId(), "unitId"),
                IntegrationLogSheetQuery.parseIds(raw.assetId(), "assetId"),
                after == null ? IntegrationCursor.NO_ID : after.id(),
                raw.page() == null || raw.page() < 0 ? 0 : raw.page(),
                limits.resolve(raw.size()));
    }

    /**
     * Refused, never dropped, like the log-sheet list: {@code statuses=DRAFT} silently answered
     * with the submitted filings would tell the caller nobody ever keeps a draft.
     */
    private static Set<FormSubmissionStatus> parseStatuses(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_STATUSES;
        }
        Set<FormSubmissionStatus> parsed = new LinkedHashSet<>();
        Set<String> rejected = new LinkedHashSet<>();
        for (String candidate : IntegrationLogSheetQuery.tokens(raw, "statuses")) {
            FormSubmissionStatus status = null;
            for (FormSubmissionStatus option : FormSubmissionStatus.values()) {
                if (option.name().equalsIgnoreCase(candidate)) {
                    status = option;
                }
            }
            if (status == null || !EXPOSABLE_STATUSES.contains(status)) {
                rejected.add(candidate);
            } else {
                parsed.add(status);
            }
        }
        if (!rejected.isEmpty()) {
            throw new IllegalArgumentException("Unsupported status " + rejected
                    + ". This API exposes finished form filings only; allowed values are "
                    + "[APPROVED, SUBMITTED, VOIDED].");
        }
        return parsed.isEmpty() ? DEFAULT_STATUSES : Set.copyOf(parsed);
    }

    /**
     * Form codes, case-insensitive. A code that names no form matches nothing rather than being
     * refused, for the same reason an unknown id is not: refusing it would answer «which forms
     * does this plant have».
     */
    private static Set<String> parseFormCodes(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String candidate : IntegrationLogSheetQuery.tokens(raw, "formCode")) {
            if (candidate.length() > MAX_FORM_CODE_LENGTH) {
                throw new IllegalArgumentException("'formCode' has a value longer than "
                        + MAX_FORM_CODE_LENGTH + " characters.");
            }
            codes.add(candidate.toLowerCase(Locale.ROOT));
        }
        return codes.isEmpty() ? null : Set.copyOf(codes);
    }
}
