package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.dto.LogSheetProgressItem;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.service.LogSheetService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A tablet sends every asset it holds when a round is finished. One of those values may have been
 * replaced since the tablet last heard, and the old copy must not come back over it (issue S-55).
 */
@Transactional
class StaleReadingIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired LogSheetService sheets;
    @Autowired LogSheetEntryRevisionRepository revisions;
    @Autowired EntityManager em;

    RoundScenario plant;
    LogSheet sheet;
    long now;
    long first;
    long second;

    @BeforeEach
    void setUp() {
        plant = new RoundScenario(context, 2);
        sheet = plant.round(plant.reza);
        now = System.currentTimeMillis();
        first = now - 50_000L;
        second = now - 40_000L;
    }

    @Test
    void theOperatorsOwnOlderValueDoesNotReplaceTheOneTheySentAfterIt() {
        progress(plant.reading(0, Map.of("temp", 65), first));
        progress(plant.reading(0, Map.of("temp", 82), second));

        finish(plant.reading(0, Map.of("temp", 65), first), plant.reading(1, Map.of("temp", 30), now - 5_000L));

        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 82);
        assertThat(plant.entry(sheet, 0).getUpdatedAt()).isEqualTo(second);
        assertThat(plant.entry(sheet, 0).getMaxSeverity()).as("judged by what stands").isEqualTo("DANGER");
        assertThat(plant.entry(sheet, 1).getFormData()).as("the other asset is taken").containsEntry("temp", 30);
        assertThat(revisions.countByLogSheetId(sheet.getId())).as("nothing was replaced again").isEqualTo(1);
    }

    @Test
    void aCorrectionMadeInThePanelMeanwhileStandsUnderTheSupervisorsName() {
        progress(plant.reading(0, Map.of("temp", 65), first));
        inThePanel(Map.of("temp", "71"));

        finish(plant.reading(0, Map.of("temp", 65), first));

        assertThat(String.valueOf(plant.entry(sheet, 0).getFormData().get("temp"))).isEqualTo("71");
        assertThat(plant.entry(sheet, 0).getFilledByUserId()).isEqualTo(plant.supervisor.getId());
        assertThat(plant.entry(sheet, 0).getEntrySource()).isEqualTo(LogSheetEntrySource.WEB);
    }

    @Test
    void aValueRemovedInThePanelDoesNotComeBackAndOneBroughtBackOnPurposeDoes() {
        progress(plant.reading(0, Map.of("temp", 65), first));
        inThePanel(Map.of("temp", ""));

        progress(plant.reading(0, Map.of("temp", 65), first));
        assertThat(plant.entry(sheet, 0).getFormData()).doesNotContainEntry("temp", 65);

        // «بازیابی» on the tablet gives the reading the time it was brought back at.
        progress(plant.reading(0, Map.of("temp", 65), now - 1_000L));
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 65);
    }

    @Test
    void theSameNumberReadAgainIsANewReading() {
        progress(plant.reading(0, Map.of("temp", 65), first));
        progress(plant.reading(0, Map.of("temp", 82), second));

        // The clock was set back between the two, so the new reading even has the older time.
        finish(plant.reading(0, Map.of("temp", 65), first - 1L));

        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 65);
    }

    @Test
    void aCopyWithAnythingElseInItIsNotTheOldOne() {
        progress(plant.reading(0, Map.of("temp", 65), first));
        progress(plant.reading(0, Map.of("temp", 82), second));

        finish(plant.reading(0, Map.of("temp", 65, "note", "دوباره دیده شد"), first));

        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("note", "دوباره دیده شد");
    }

    /** A tablet sends a first reading with the time it was recorded and no time of an edit. */
    @Test
    void aFirstReadingIsRecognisedByTheTimeItWasRecorded() {
        progress(firstReading(65, first));
        progress(plant.reading(0, Map.of("temp", 82), second));

        finish(firstReading(65, first));

        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 82);
    }

    @Test
    void aReadingWithNoTimeAtAllIsAnsweredAsBefore() {
        progress(plant.reading(0, Map.of("temp", 65), first));
        progress(plant.reading(0, Map.of("temp", 82), second));
        LogSheetEntryDto untimed = firstReading(65, first);
        untimed.setCreatedAt(null);

        finish(untimed);

        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 65);
    }

    private LogSheetEntryDto firstReading(int temp, long at) {
        LogSheetEntryDto entry = plant.reading(0, Map.of("temp", temp), at);
        entry.setUpdatedAt(null);
        return entry;
    }

    private void progress(LogSheetEntryDto... entries) {
        LogSheetProgressItem item = new LogSheetProgressItem();
        item.setServerId(sheet.getId());
        item.setLocalId("tablet");
        item.setEntries(List.of(entries));
        assertThat(plant.as(plant.reza, "OPERATOR", () -> sheets.saveProgressBatch(List.of(item)).getFirst()).getOutcome())
                .isIn("SAVED", "NO_CHANGE");
        clear();
    }

    private void finish(LogSheetEntryDto... entries) {
        assertThat(plant.submit(plant.reza, plant.submission(sheet, now, null, entries)).getOutcome()).isEqualTo("SUBMITTED");
        clear();
    }

    private void inThePanel(Map<String, Object> values) {
        plant.as(plant.supervisor, "ADMIN", () -> {
            sheets.saveDraftFromWeb(sheet.getId(), Map.of(String.valueOf(plant.entry(sheet, 0).getId()), values));
        });
        clear();
    }

    private void clear() {
        em.flush();
        em.clear();
    }
}
