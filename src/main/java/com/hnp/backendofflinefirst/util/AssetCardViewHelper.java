package com.hnp.backendofflinefirst.util;

import com.hnp.backendofflinefirst.domain.AssetCriticality;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Labels and columns for the panel's asset card (V57), so the fragment holds markup only.
 * Every method accepts null: a deferred fill page has no field list, and an asset deleted after
 * the round was raised has no card.
 */
@Component("assetCardView")
public class AssetCardViewHelper {

    /** One column of the recent-rounds table: the parameter's key and the label to print. */
    public record Column(String key, String label) {
    }

    /**
     * A parameter that already has a live alarm when the round is opened: its key, the label to
     * print and the worst severity ({@code DANGER} or {@code WARNING}).
     */
    /**
     * One column of the card's history (2026-12-13): an accepted round or an accepted form filing,
     * newest first. {@code title} is the form's title for a filing and null for a round.
     */
    public record HistoryColumn(boolean fromForm, long id, long at, String maxSeverity,
                                List<String> breachedFields, Map<String, String> values, String title) {
    }

    /**
     * The card's rounds and filings in one order — time descending, a round before a filing at one
     * instant — for the history table. Empty when the card holds neither.
     */
    public List<HistoryColumn> history(AssetCardDto card) {
        if (card == null) {
            return List.of();
        }
        List<HistoryColumn> out = new ArrayList<>();
        if (card.recentRounds() != null) {
            for (AssetCardDto.RecentRound round : card.recentRounds()) {
                out.add(new HistoryColumn(false, round.logSheetId(), round.acceptedAt(), round.maxSeverity(),
                        round.breachedFields(), round.values(), null));
            }
        }
        if (card.recentFilings() != null) {
            for (AssetCardDto.RecentFiling filing : card.recentFilings()) {
                out.add(new HistoryColumn(true, filing.formSubmissionId(), filing.readAt(), filing.maxSeverity(),
                        filing.breachedFields(), filing.values(), filing.formTitle()));
            }
        }
        out.sort(java.util.Comparator.comparingLong(HistoryColumn::at).reversed()
                .thenComparing(HistoryColumn::fromForm)
                .thenComparing(java.util.Comparator.comparingLong(HistoryColumn::id).reversed()));
        return out;
    }

    public record AlarmedField(String key, String label, String severity) {
    }

    public String criticalityLabel(String stored) {
        return AssetCriticality.labelOf(stored);
    }

    /**
     * The tooltip of the register's «قاعدهٔ اختصاصی» badge: what the asset carries of its own in
     * alarm behaviour, in one line — e.g. «۲ قاعدهٔ اختصاصی · ۱ استثنا · فقط قواعد خودش».
     */
    public String ownAlarmSettingsTitle(com.hnp.backendofflinefirst.service.alarm.AlarmRuleService.OwnAlarmSettings own) {
        if (own == null) {
            return "";
        }
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (own.rules() > 0) {
            parts.add(String.format(java.util.Locale.forLanguageTag("fa-IR"), "%d قاعدهٔ اختصاصی", own.rules()));
        }
        if (own.exceptions() > 0) {
            parts.add(String.format(java.util.Locale.forLanguageTag("fa-IR"), "%d استثنا روی قاعدهٔ کلاس", own.exceptions()));
        }
        if (own.ownRulesOnly()) {
            parts.add("فقط قواعد خودش");
        }
        return String.join(" · ", parts);
    }

    public String alarmLevelLabel(String level) {
        if ("DANGER".equals(level)) {
            return "خطر";
        }
        if ("WARNING".equals(level)) {
            return "هشدار";
        }
        return "عادی";
    }

    public String severityLabel(String severity) {
        if ("DANGER".equals(severity)) {
            return "خطر";
        }
        if ("WARNING".equals(severity)) {
            return "هشدار";
        }
        return "عادی";
    }

    public String conditionLabel(String state) {
        com.hnp.backendofflinefirst.domain.AssetConditionState parsed =
                com.hnp.backendofflinefirst.domain.AssetConditionState.parse(state);
        return parsed == null ? "" : parsed.labelFa();
    }

    public String priorityLabel(String priority) {
        if (priority == null) {
            return "";
        }
        try {
            return com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority.valueOf(priority).labelFa();
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    public String needStateLabel(String state) {
        com.hnp.backendofflinefirst.domain.MaintenanceNeedState parsed =
                com.hnp.backendofflinefirst.domain.MaintenanceNeedState.parse(state);
        return parsed == null ? "" : parsed.labelFa();
    }

    public String alarmStateLabel(String state) {
        if ("ACKNOWLEDGED".equals(state)) {
            return "در حال پیگیری";
        }
        if ("OPEN".equals(state)) {
            return "باز";
        }
        return "";
    }

    /**
     * Field types whose answer is not a value to glance at; {@code displayValues} never sends them,
     * so a row for one would be dashes forever.
     */
    private static final java.util.Set<String> NOT_A_READING =
            java.util.Set.of("image", "audio", "video", "signature", "location", "lines");

    /** The parameters a form was sent for its equipment, as the field list {@link #columns} orders and names rows by. */
    public List<FieldDefinition> named(List<com.hnp.backendofflinefirst.dto.FormAssetCardDto.Parameter> parameters) {
        return parameters == null ? List.of() : parameters.stream().map(parameter -> {
            FieldDefinition def = new FieldDefinition();
            def.setKey(parameter.key());
            def.setLabel(parameter.label());
            return def;
        }).toList();
    }

    /**
     * Every reading parameter of the round, in its field order and with its labels, answered or
     * not: the rows of the history table, which puts parameters down and rounds across. A blank
     * prints as a dash, so a parameter left empty in the last rounds still shows that it was.
     * Showing only the answered ones left a card with one row when the last rounds answered only
     * the status. A key no field names any more is still shown, under its own key, after the named
     * ones: a reading does not vanish from history because its field was renamed.
     */
    public List<Column> columns(AssetCardDto card, List<FieldDefinition> defs) {
        List<HistoryColumn> history = history(card);
        if (history.isEmpty()) {
            return List.of();
        }
        Map<String, Boolean> answered = new LinkedHashMap<>();
        for (HistoryColumn column : history) {
            if (column.values() != null) {
                column.values().keySet().forEach(key -> answered.put(key, Boolean.TRUE));
            }
        }
        List<Column> columns = new ArrayList<>();
        if (defs != null) {
            for (FieldDefinition def : defs) {
                if (def == null || def.getKey() == null) {
                    continue;
                }
                boolean wasAnswered = answered.remove(def.getKey()) != null;
                if (wasAnswered || !NOT_A_READING.contains(def.getDataType())) {
                    columns.add(new Column(def.getKey(), def.getLabel() == null ? def.getKey() : def.getLabel()));
                }
            }
        }
        answered.keySet().forEach(key -> columns.add(new Column(key, key)));
        return columns;
    }

    public String valueOf(AssetCardDto.RecentRound round, String key) {
        if (round == null || round.values() == null || key == null) {
            return "";
        }
        String value = round.values().get(key);
        return value == null ? "" : value;
    }

    public String valueOf(HistoryColumn column, String key) {
        if (column == null || column.values() == null || key == null) {
            return "";
        }
        String value = column.values().get(key);
        return value == null ? "" : value;
    }

    public boolean breached(HistoryColumn column, String key) {
        return column != null && column.breachedFields() != null && key != null
                && column.breachedFields().contains(key);
    }

    /**
     * The worst live alarm on one parameter ({@code DANGER}, {@code WARNING}), or null, for the
     * mark on its history row. A restricted alarm counts: another unit's details stay hidden, but
     * the parameter still deserves care.
     */
    public String alarmOf(AssetCardDto card, String key) {
        if (card == null || card.alarms() == null || key == null) {
            return null;
        }
        String worst = null;
        for (AssetCardDto.LiveAlarm alarm : card.alarms()) {
            if (!key.equals(alarm.fieldKey())) {
                continue;
            }
            if ("DANGER".equals(alarm.severity())) {
                return "DANGER";
            }
            worst = "WARNING";
        }
        return worst;
    }

    /**
     * Every parameter with a live alarm, one entry each at its worst severity, dangers first and
     * otherwise in the card's order — for the line on the fill page that says, before anything is
     * typed, which parameters were already in alarm. A restricted alarm counts, as in
     * {@link #alarmOf}; an alarm with no parameter key is left out, because it has no field to name.
     */
    public List<AlarmedField> alarmedFields(AssetCardDto card) {
        if (card == null || card.alarms() == null) {
            return List.of();
        }
        Map<String, AlarmedField> byKey = new LinkedHashMap<>();
        for (AssetCardDto.LiveAlarm alarm : card.alarms()) {
            String key = alarm.fieldKey();
            if (key == null || key.isBlank()) {
                continue;
            }
            AlarmedField seen = byKey.get(key);
            String label = seen != null ? seen.label()
                    : (alarm.fieldLabel() != null && !alarm.fieldLabel().isBlank() ? alarm.fieldLabel() : key);
            String severity = (seen != null && "DANGER".equals(seen.severity())) || "DANGER".equals(alarm.severity())
                    ? "DANGER" : "WARNING";
            byKey.put(key, new AlarmedField(key, label, severity));
        }
        List<AlarmedField> fields = new ArrayList<>(byKey.values());
        fields.sort(java.util.Comparator.comparing(field -> !"DANGER".equals(field.severity())));
        return fields;
    }

    public boolean breached(AssetCardDto.RecentRound round, String key) {
        return round != null && round.breachedFields() != null && key != null
                && round.breachedFields().contains(key);
    }
}
