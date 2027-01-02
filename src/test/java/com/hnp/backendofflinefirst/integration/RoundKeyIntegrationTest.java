package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetProgressItem;
import com.hnp.backendofflinefirst.dto.NfcFaultReportDto;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos;
import com.hnp.backendofflinefirst.excuse.service.ExcuseDelivery;
import com.hnp.backendofflinefirst.service.AttachmentService;
import com.hnp.backendofflinefirst.service.LogSheetBundleService;
import com.hnp.backendofflinefirst.service.LogSheetService;
import com.hnp.backendofflinefirst.service.NfcFaultReportService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Each round's own key (V92). Work a tablet did for a round that once had this id is answered like work
 * for a round that does not exist, on all five ways it can arrive; a tablet that sends no key is as before.
 */
@Transactional
class RoundKeyIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String ANOTHER = UUID.randomUUID().toString();

    @Autowired WebApplicationContext context;
    @Autowired LogSheetService rounds;
    @Autowired LogSheetBundleService bundles;
    @Autowired NfcFaultReportService faults;
    @Autowired ExcuseDelivery excuses;
    @Autowired AttachmentService attachments;
    @Autowired JdbcTemplate jdbc;

    RoundScenario plant;
    LogSheet sheet;
    long now;

    @BeforeEach
    void setUp() {
        plant = new RoundScenario(context, 1);
        now = System.currentTimeMillis();
        sheet = plant.round(plant.ali);
    }

    @Test
    void theTabletReceivesTheKeyTheDatabaseHolds() {
        var sent = plant.as(plant.ali, "OPERATOR", () -> bundles.buildFullBundle(sheet.getId())).getSheet().getRoundKey();

        assertThat(sent).isEqualTo(jdbc.queryForObject("SELECT round_key FROM log_sheets WHERE id = ?", UUID.class, sheet.getId()));
        assertThat(plant.round(plant.ali).getRoundKey()).isNotEqualTo(sent);
    }

    @Test
    void aCompletionForAnotherRoundIsNotStoredOnThisOne() {
        LogSheetDto work = plant.submission(sheet, now - 1000, null, plant.reading(0, Map.of("temp", 20), now - 2000));
        work.setRoundKey(ANOTHER);
        var refused = plant.as(plant.ali, "OPERATOR", () -> rounds.submitBatch(List.of(work))).getFirst();
        assertThat(refused.getOutcome()).isEqualTo("ERROR");
        assertThat(refused.getError()).isEqualTo("Log sheet not found on server.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM log_sheet_void_submissions WHERE log_sheet_id = ?", Long.class, sheet.getId())).isZero();

        work.setRoundKey(sheet.getRoundKey().toString().toUpperCase());
        assertThat(plant.as(plant.ali, "OPERATOR", () -> rounds.submitBatch(List.of(work))).getFirst().getOutcome()).isEqualTo("SUBMITTED");
    }

    @Test
    void neitherAreProgressFaultsExcusesAndFiles() {
        LogSheetProgressItem progress = new LogSheetProgressItem();
        progress.setServerId(sheet.getId());
        progress.setEntries(List.of(plant.reading(0, Map.of("temp", 20), now - 2000)));
        NfcFaultReportDto fault = new NfcFaultReportDto();
        fault.setLogSheetId(sheet.getId());
        fault.setAssetId(plant.reading(0, Map.of(), now).getAssetId());
        fault.setReason("شکسته");

        progress.setRoundKey(ANOTHER);
        fault.setRoundKey(ANOTHER);
        assertThat(progress(progress)).isEqualTo("ERROR");
        assertThat(fault(fault, "f1")).isEqualTo("ERROR");
        assertThat(excuse(ANOTHER)).isEqualTo("REFUSED");
        assertThatThrownBy(() -> attachments.requireRound(sheet.getId(), ANOTHER)).hasMessage("Log sheet not found.");

        // The round's own key, and no key at all.
        for (String key : new String[]{sheet.getRoundKey().toString(), null}) {
            progress.setRoundKey(key);
            fault.setRoundKey(key);
            assertThat(progress(progress)).isEqualTo("SAVED");
            assertThat(fault(fault, "f" + key)).isEqualTo("CREATED");
            assertThat(excuse(key)).isEqualTo("RECORDED");
            assertThatCode(() -> attachments.requireRound(sheet.getId(), key)).doesNotThrowAnyException();
        }
    }

    private String progress(LogSheetProgressItem item) {
        return plant.as(plant.ali, "OPERATOR", () -> rounds.saveProgressBatch(List.of(item))).getFirst().getOutcome();
    }

    private String fault(NfcFaultReportDto report, String action) {
        report.setClientActionId(action);
        return plant.as(plant.ali, "OPERATOR", () -> faults.submitBatch(List.of(report))).getFirst().getOutcome();
    }

    private String excuse(String key) {
        return plant.as(plant.ali, "OPERATOR", () -> excuses.deliver(List.of(new ExcuseDtos.Request(
                sheet.getId(), "WEATHER", null, now - 1000, "e" + key, key)), plant.ali.getId())).getFirst().outcome();
    }
}
