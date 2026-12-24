package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.service.LogSheetAssignmentService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A supervisor acts on a round at the moment its completion arrives. Read without a lock, the round
 * was written back as it had been before the completion: a finished round became «لغوشده» and its
 * completion time was gone. Found by racing the live server on 2026-12-24.
 *
 * <p>Deliberately not transactional: the race exists only between committed transactions.
 */
class SupervisorActionAgainstCompletionIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired LogSheetAssignmentService assignments;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;

    @Test
    void cancellingWaitsForTheCompletionAndIsThenRefused() throws Exception {
        assertCompletionSurvives((plant, sheet) ->
                assignments.cancel(sheet.getId(), plant.supervisor.getId(), ActionSource.WEB, "هوا خراب است"));
    }

    @Test
    void extendingWaitsForTheCompletionAndIsThenRefused() throws Exception {
        assertCompletionSurvives((plant, sheet) -> assignments.extend(sheet.getId(), plant.supervisor.getId(),
                System.currentTimeMillis() + 7_200_000L, ActionSource.WEB, null));
    }

    private interface SupervisorAction {
        void on(RoundScenario plant, LogSheet sheet);
    }

    private void assertCompletionSurvives(SupervisorAction action) throws Exception {
        RoundScenario plant = new RoundScenario(context, 1);
        LogSheet sheet = plant.round(plant.ali);
        long finished = System.currentTimeMillis() - 1000;
        CountDownLatch submitted = new CountDownLatch(1);
        CountDownLatch mayCommit = new CountDownLatch(1);

        try (var pool = Executors.newFixedThreadPool(2)) {
            var completion = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                plant.submit(plant.ali, plant.submission(sheet, finished, null, plant.reading(0, Map.of("temp", 20), finished)));
                submitted.countDown();
                await(mayCommit);
            }));
            assertThat(submitted.await(20, TimeUnit.SECONDS)).isTrue();
            var supervisor = pool.submit(() -> plant.as(plant.supervisor, "SUPERVISOR", () -> action.on(plant, sheet)));

            assertThatThrownBy(() -> supervisor.get(1, TimeUnit.SECONDS)).as("waits for the round").isInstanceOf(TimeoutException.class);
            mayCommit.countDown();
            completion.get(20, TimeUnit.SECONDS);
            assertThatThrownBy(() -> supervisor.get(20, TimeUnit.SECONDS)).hasRootCauseInstanceOf(IllegalStateException.class);
        }

        Consumer<Map<String, Object>> stillFinished = row -> {
            assertThat(row.get("status")).isEqualTo("SUBMITTED");
            assertThat(row.get("completed_at")).isEqualTo(finished);
            assertThat(row.get("completed_by_user_id")).isEqualTo(plant.ali.getId());
        };
        assertThat(jdbc.queryForMap("SELECT status, completed_at, completed_by_user_id FROM log_sheets WHERE id = ?", sheet.getId()))
                .satisfies(stillFinished);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
