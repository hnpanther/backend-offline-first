package com.hnp.backendofflinefirst.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * What an operator sees about an asset before writing its next reading (V57): how important it
 * is, the state it was last set to, whether an alarm is open on it, and its last accepted rounds.
 *
 * <p>Carried on every entry of a round bundle so the tablet shows it offline, and rendered on the
 * panel's fill page. A snapshot of the moment the round was sent, never refreshed on the tablet
 * until the next pull.
 *
 * @param criticality      {@code CRITICAL}, {@code IMPORTANT}, {@code NORMAL}, or absent when unclassified
 * @param operationalStatus the asset's current status text, absent when none was ever set
 * @param alarmLevel       {@code NORMAL}, {@code WARNING} or {@code DANGER}: the worst live alarm
 * @param alarms           live alarms, worst first
 * @param recentRounds     the last accepted rounds of this asset, newest first, never the round shown
 * @param condition        the effective condition (V58): {@code NORMAL}, {@code MONITORING},
 *                         {@code WARNING}, {@code DANGER}, {@code CRITICAL} or {@code UNKNOWN}
 * @param conditionReviewed whether an engineer set it rather than the system suggesting it
 * @param needs            live maintenance needs (V58), most urgent first; absent when none
 * @param historyMaxRounds how many rounds, counted from the newest and the card's own included,
 *                         «more history» may reach (V66); the tablet offers the button only when
 *                         this is more than the card holds
 * @param asOf             server time (epoch millis) the card was read — what an offline tablet
 *                         shows as «به‌روز تا», because an alarm may have opened or closed since
 * @param recentFilings    the last accepted form filings that recorded readings on this asset
 *                         (2026-12-13), newest first, as many as {@code recentRounds} may hold;
 *                         absent when there are none, and from a server before this field. A
 *                         separate list rather than rows inside {@code recentRounds}, so a tablet
 *                         that reads only rounds is never handed a «round» with no sheet
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AssetCardDto(String criticality,
                           String operationalStatus,
                           String alarmLevel,
                           List<LiveAlarm> alarms,
                           List<RecentRound> recentRounds,
                           String condition,
                           boolean conditionReviewed,
                           List<LiveNeed> needs,
                           long asOf,
                           Integer historyMaxRounds,
                           List<RecentFiling> recentFilings) {

    public static final String NORMAL = "NORMAL";

    /** A card without form filings — the shape before 2026-12-13. */
    public AssetCardDto(String criticality, String operationalStatus, String alarmLevel, List<LiveAlarm> alarms,
                        List<RecentRound> recentRounds, String condition, boolean conditionReviewed,
                        List<LiveNeed> needs, long asOf, Integer historyMaxRounds) {
        this(criticality, operationalStatus, alarmLevel, alarms, recentRounds, condition, conditionReviewed,
                needs, asOf, historyMaxRounds, null);
    }

    /**
     * One live alarm. An alarm raised in a unit the viewer may not see keeps only what is needed
     * to read the next value with care — the parameter and how bad it is ({@code restricted}).
     * The id, the state, the time, the value and the expected action belong to that unit.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LiveAlarm(String fieldKey,
                            String fieldLabel,
                            String severity,
                            boolean restricted,
                            Long alarmId,
                            String state,
                            Long since,
                            String lastValue,
                            String expectedAction) {
    }

    /**
     * One live maintenance need (V58). A need raised in a unit the viewer may not see keeps its
     * type and priority only ({@code restricted}): enough to know the bearing is already reported,
     * not another unit's id, text or progress.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LiveNeed(String typeLabel,
                           String priority,
                           boolean restricted,
                           Long needId,
                           String state,
                           Long raisedAt,
                           String description) {
    }

    /**
     * One accepted round of this asset: when it was accepted, its sheet, the worst severity of
     * its readings, which of them breached, and each simple answer formatted for display.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RecentRound(long logSheetId,
                              long acceptedAt,
                              String maxSeverity,
                              List<String> breachedFields,
                              Map<String, String> values) {
    }

    /**
     * One accepted form filing that recorded readings on this asset (2026-12-13): when it was
     * read (device time, else submission), the filing, the form's title, the worst stored severity
     * of its readings, which of them breached, and each reading formatted for display, keyed by
     * the parameter's key. Only asset-parameter lines of number, select and multiselect
     * parameters are readings ({@code form_parameter_readings}, V40).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RecentFiling(long formSubmissionId,
                               long readAt,
                               String formTitle,
                               String maxSeverity,
                               List<String> breachedFields,
                               Map<String, String> values) {
    }

    /**
     * A page of older history for the online «more history»; {@code next} is absent on the last
     * page.
     *
     * @param rounds       the page's rounds, newest first; empty when only filings were asked for
     * @param maxRounds    the ceiling in force (V66), counted from the newest occasion — a round,
     *                     or under {@code source=all|form} a filing too
     * @param limitReached present and {@code true} only when older history exists beyond the
     *                     ceiling, so the tablet can say the rest is in the reports rather than
     *                     that there is nothing older
     * @param filings      the page's filings, newest first (2026-12-13); absent unless the request
     *                     asked for {@code source=all} or {@code source=form}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HistoryPage(List<RecentRound> rounds, Cursor next, Integer maxRounds, Boolean limitReached,
                              List<RecentFiling> filings) {

        public HistoryPage(List<RecentRound> rounds, Cursor next, Integer maxRounds, Boolean limitReached) {
            this(rounds, next, maxRounds, limitReached, null);
        }
    }

    /**
     * Keyset cursor: history strictly older than this point. The order is time descending, at one
     * instant a round before a filing, and then the id descending. A round's cursor carries
     * {@code beforeSheetId}; a filing's carries {@code beforeFilingId} (2026-12-13), and a client
     * sends back whichever it was given.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Cursor(long beforeAt, Long beforeSheetId, Long beforeFilingId) {

        public Cursor(long beforeAt, long beforeSheetId) {
            this(beforeAt, Long.valueOf(beforeSheetId), null);
        }
    }
}
