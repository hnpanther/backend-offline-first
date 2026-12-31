package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.BatchTooLargeException;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.service.LogSheetService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * One transaction per item, as the README says (issue R-70). Deliberately not transactional: a test
 * transaction would swallow the commit boundaries this is about.
 */
class SubmitBatchIsolationIntegrationTest extends AbstractPostgresIntegrationTest {

    /** {@code app.sync.batch-max-items}. */
    private static final int LIMIT = 500;

    @Autowired BeanFactory beans;
    @Autowired WebApplicationContext context;
    @Autowired LogSheetService service;
    @Autowired JdbcTemplate jdbc;

    @Test
    void aStorageFailureInTheMiddleKeepsBothNeighboursAndAReplayDoublesNothing() {
        RoundScenario plant = new RoundScenario(beans, 1);
        List<LogSheet> rounds = IntStream.range(0, 3).mapToObj(i -> plant.round(plant.ali)).toList();
        long now = System.currentTimeMillis();
        List<LogSheetDto> batch = rounds.stream()
                .map(round -> plant.submission(round, now, null, plant.reading(0, Map.of("temp", 40), now))).toList();

        jdbc.execute("""
                CREATE FUNCTION test_fail_one_round() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'disk full'; END $$""");
        jdbc.execute("CREATE TRIGGER trg_test_fail_one_round BEFORE UPDATE ON log_sheets FOR EACH ROW WHEN (NEW.id = "
                + rounds.get(1).getId() + ") EXECUTE FUNCTION test_fail_one_round()");
        List<LogSheetSubmitResult> first;
        try {
            first = send(plant, batch);
        } finally {
            jdbc.execute("DROP TRIGGER trg_test_fail_one_round ON log_sheets");
            jdbc.execute("DROP FUNCTION test_fail_one_round()");
        }

        assertThat(first).extracting(LogSheetSubmitResult::getOutcome).containsExactly("SUBMITTED", "ERROR", "SUBMITTED");
        assertThat(rounds).extracting(round -> plant.sheet(round).getStatus())
                .containsExactly(LogSheetStatus.SUBMITTED, LogSheetStatus.IN_PROGRESS, LogSheetStatus.SUBMITTED);
        assertThat(plant.entry(rounds.get(1), 0).getFormData()).isNullOrEmpty();

        assertThat(send(plant, batch)).extracting(LogSheetSubmitResult::getOutcome)
                .containsExactly("DUPLICATE", "SUBMITTED", "DUPLICATE");
        for (LogSheet round : rounds) {
            assertThat(plant.entry(round, 0).getFormData()).containsEntry("temp", 40);
            assertThat(plant.kept(round)).isEmpty();
        }
    }

    @Test
    void anOversizedBatchTouchesNothingAndSaysWhyInAWayTheTabletCanActOn() throws Exception {
        RoundScenario plant = new RoundScenario(beans, 1);
        LogSheet round = plant.round(plant.ali);
        long now = System.currentTimeMillis();
        LogSheetDto real = plant.submission(round, now, null, plant.reading(0, Map.of("temp", 40), now));
        List<LogSheetDto> batch = java.util.stream.Stream.concat(java.util.stream.Stream.of(real),
                IntStream.range(0, LIMIT).mapToObj(i -> new LogSheetDto())).toList();

        assertThatThrownBy(() -> send(plant, batch)).isInstanceOf(BatchTooLargeException.class);
        assertThat(plant.sheet(round).getStatus()).isEqualTo(LogSheetStatus.IN_PROGRESS);

        String body = "{\"logSheets\":[" + String.join(",", java.util.Collections.nCopies(LIMIT + 1, "{}")) + "]}";
        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                .perform(post("/api/log-sheets/batch").with(authentication(plant.signIn(plant.ali, "OPERATOR")))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BATCH_TOO_LARGE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("500")));
    }

    private List<LogSheetSubmitResult> send(RoundScenario plant, List<LogSheetDto> batch) {
        return plant.as(plant.ali, "OPERATOR", () -> service.submitBatch(batch));
    }
}
