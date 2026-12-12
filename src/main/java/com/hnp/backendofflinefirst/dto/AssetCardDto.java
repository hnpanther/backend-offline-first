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
                           Integer historyMaxRounds) {

    public static final String NORMAL = "NORMAL";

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
     * A page of older rounds for the online history; {@code next} is absent on the last page.
     *
     * @param maxRounds    the ceiling in force (V66), counted from the newest round
     * @param limitReached present and {@code true} only when older rounds exist beyond the
     *                     ceiling, so the tablet can say the rest is in the reports rather than
     *                     that there is nothing older
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HistoryPage(List<RecentRound> rounds, Cursor next, Integer maxRounds, Boolean limitReached) {
    }

    /** Keyset cursor: rounds strictly older than this pair. */
    public record Cursor(long beforeAt, long beforeSheetId) {
    }
}
