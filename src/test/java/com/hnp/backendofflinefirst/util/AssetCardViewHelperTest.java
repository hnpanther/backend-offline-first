package com.hnp.backendofflinefirst.util;

import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The panel's history table: rows are parameters, so their order and alarm mark matter. */
class AssetCardViewHelperTest {

    private final AssetCardViewHelper helper = new AssetCardViewHelper();

    private static AssetCardDto.LiveAlarm alarm(String key, String severity, boolean restricted) {
        return new AssetCardDto.LiveAlarm(key, null, severity, restricted, null, null, null, null, null);
    }

    private static AssetCardDto card(List<AssetCardDto.LiveAlarm> alarms, List<AssetCardDto.RecentRound> rounds) {
        return new AssetCardDto(null, null, "WARNING", alarms, rounds, null, false, null, 0L, null);
    }

    private static FieldDefinition def(String key, String label) {
        return def(key, label, "number");
    }

    private static FieldDefinition def(String key, String label, String dataType) {
        FieldDefinition def = new FieldDefinition();
        def.setKey(key);
        def.setLabel(label);
        def.setDataType(dataType);
        return def;
    }

    @Test
    void rowsFollowTheFormAndKeepAnUnnamedKeyLast() {
        Map<String, String> newer = new LinkedHashMap<>();
        newer.put("old_key", "7");
        newer.put("amp", "42");
        AssetCardDto card = card(null, List.of(
                new AssetCardDto.RecentRound(2, 20, "DANGER", List.of("amp"), newer),
                new AssetCardDto.RecentRound(1, 10, "OK", null, Map.of("pressure", "4"))));

        assertThat(helper.columns(card, List.of(def("pressure", "فشار"), def("amp", "جریان"), def("temp", "دما"))))
                .extracting(AssetCardViewHelper.Column::key)
                .containsExactly("pressure", "amp", "temp", "old_key");
        assertThat(helper.breached(card.recentRounds().get(0), "amp")).isTrue();
        assertThat(helper.valueOf(card.recentRounds().get(1), "amp")).isEmpty();
    }

    @Test
    void everyReadingParameterHasARowEvenWhenTheLastRoundsLeftItBlank() {
        // The field report: three rounds answered only the status, and the card showed one row.
        AssetCardDto card = card(null, List.of(
                new AssetCardDto.RecentRound(3, 30, "OK", null, Map.of("status", "Hot Standby")),
                new AssetCardDto.RecentRound(2, 20, "OK", null, Map.of("status", "Hot Standby"))));

        assertThat(helper.columns(card, List.of(
                def("pressure", "فشار"),
                def("photo", "عکس", "image"),
                def("voice", "صدا", "audio"),
                def("where", "محل", "location"),
                def("parts", "قطعات", "lines"),
                def("sign", "امضا", "signature"),
                def("status", "وضعیت", "select"))))
                .extracting(AssetCardViewHelper.Column::key)
                .containsExactly("pressure", "status");
        assertThat(helper.valueOf(card.recentRounds().get(0), "pressure")).isEmpty();
        assertThat(helper.columns(card(null, List.of()), List.of(def("pressure", "فشار")))).isEmpty();
    }

    @Test
    void alarmMarkIsTheWorstLiveAlarmOnTheParameterRestrictedIncluded() {
        AssetCardDto card = card(List.of(
                alarm("amp", "WARNING", false),
                alarm("amp", "DANGER", true),
                alarm("temp", "WARNING", false)), null);

        assertThat(helper.alarmOf(card, "amp")).isEqualTo("DANGER");
        assertThat(helper.alarmOf(card, "temp")).isEqualTo("WARNING");
        assertThat(helper.alarmOf(card, "pressure")).isNull();
        assertThat(helper.alarmOf(null, "amp")).isNull();
        assertThat(helper.alarmOf(card(null, null), "amp")).isNull();
    }

    @Test
    void alarmedFieldsNameEachParameterOnceAtItsWorstSeverityDangersFirst() {
        AssetCardDto.LiveAlarm amberPressure = new AssetCardDto.LiveAlarm(
                "pressure", "فشار", "WARNING", false, 1L, null, null, null, null);
        AssetCardDto.LiveAlarm redPressureElsewhere = new AssetCardDto.LiveAlarm(
                "pressure", null, "DANGER", true, null, null, null, null, null);
        AssetCardDto.LiveAlarm amberTemp = new AssetCardDto.LiveAlarm(
                "temp", null, "WARNING", false, 2L, null, null, null, null);
        AssetCardDto.LiveAlarm redAmp = new AssetCardDto.LiveAlarm(
                "amp", "جریان", "DANGER", false, 3L, null, null, null, null);
        AssetCardDto.LiveAlarm noKey = new AssetCardDto.LiveAlarm(
                null, null, "DANGER", false, 4L, null, null, null, null);
        AssetCardDto card = card(List.of(amberPressure, redPressureElsewhere, amberTemp, redAmp, noKey), null);

        assertThat(helper.alarmedFields(card)).containsExactly(
                new AssetCardViewHelper.AlarmedField("pressure", "فشار", "DANGER"),
                new AssetCardViewHelper.AlarmedField("amp", "جریان", "DANGER"),
                new AssetCardViewHelper.AlarmedField("temp", "temp", "WARNING"));
        assertThat(helper.alarmedFields(null)).isEmpty();
        assertThat(helper.alarmedFields(card(null, null))).isEmpty();
    }
}
