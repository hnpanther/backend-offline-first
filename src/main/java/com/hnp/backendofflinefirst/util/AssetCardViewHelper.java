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

    public String criticalityLabel(String stored) {
        return AssetCriticality.labelOf(stored);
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
     * The parameters any shown round answered, in the round's field order and with its labels:
     * the rows of the history table, which puts parameters down and rounds across so that every
     * parameter is on screen (a column per parameter showed only the first on a narrow screen).
     * A key no field names any more is still shown, under its own key, after the named ones: a
     * reading does not vanish from history because its field was renamed.
     */
    public List<Column> columns(AssetCardDto card, List<FieldDefinition> defs) {
        if (card == null || card.recentRounds() == null || card.recentRounds().isEmpty()) {
            return List.of();
        }
        Map<String, Boolean> answered = new LinkedHashMap<>();
        for (AssetCardDto.RecentRound round : card.recentRounds()) {
            if (round.values() != null) {
                round.values().keySet().forEach(key -> answered.put(key, Boolean.TRUE));
            }
        }
        List<Column> columns = new ArrayList<>();
        if (defs != null) {
            for (FieldDefinition def : defs) {
                if (def != null && def.getKey() != null && answered.remove(def.getKey()) != null) {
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

    public boolean breached(AssetCardDto.RecentRound round, String key) {
        return round != null && round.breachedFields() != null && key != null
                && round.breachedFields().contains(key);
    }
}
