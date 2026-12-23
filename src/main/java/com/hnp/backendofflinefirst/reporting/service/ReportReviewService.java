package com.hnp.backendofflinefirst.reporting.service;

import com.hnp.backendofflinefirst.reporting.ReportingProperties;
import com.hnp.backendofflinefirst.reporting.domain.ReportState;
import com.hnp.backendofflinefirst.reporting.entity.CustomReport;
import com.hnp.backendofflinefirst.reporting.entity.CustomReportVersion;
import com.hnp.backendofflinefirst.reporting.query.ReportRunException;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportRepository;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportVersionRepository;
import com.hnp.backendofflinefirst.reporting.schema.ReportSchemaService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Prepares the views ahead of the first reader and, whenever one of them changed, asks the database
 * whether each published report still runs. One that does not, or that reads a column whose type is
 * no longer what its author published it with, is closed to its readers with a sentence, and its
 * author sees why. Compared with what was stored at publishing, so a restart forgets nothing.
 *
 * <p>The timer only nudges: the work has a thread of its own, because every scheduled job of the
 * application shares one.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty("app.sql-reports.enabled")
public class ReportReviewService {

    private final ReportSchemaService schema;
    private final ReportRunner runner;
    private final CustomReportRepository reports;
    private final CustomReportVersionRepository versions;
    private final ReportRunLog runLog;
    private final ReportingProperties properties;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "report-views");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile long reviewed;

    @Scheduled(initialDelay = 5_000, fixedDelayString = "${app.sql-reports.view-check-ms}")
    void nudge() {
        if (busy.compareAndSet(false, true)) {
            worker.submit(() -> {
                try {
                    review();
                } catch (RuntimeException e) {
                    log.error("The report views could not be checked: {}", e.getMessage());
                } finally {
                    busy.set(false);
                }
            });
        }
    }

    /** Public for the tests; the first call compares with the database itself, and a report that could not be asked is asked again. */
    public void review() {
        if (reviewed == 0) {
            schema.reconcile();
        } else {
            schema.ensureCurrent();
        }
        long revision = schema.revision();
        if (revision != reviewed) {
            boolean all = true;
            for (CustomReport report : reports.findAll()) {
                all &= report.getState() != ReportState.PUBLISHED || review(report);
            }
            if (all) {
                reviewed = revision;
            }
        }
        runLog.deleteBefore(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(Math.max(1, properties.getRunLogDays())));
    }

    /** The statement itself, not the connection, a missing grant or a full server: those pass, and are asked again. */
    private static boolean statementIsWrong(ReportRunException e) {
        return e.getCause() instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("42") && !"42501".equals(sql.getSQLState());
    }

    /** @return false when the database could not say */
    private boolean review(CustomReport report) {
        CustomReportVersion version = versions.findById(report.getPublishedVersionId()).orElseThrow();
        String note = null;
        boolean blocking = false;
        try {
            runner.check(version.getQueryText(), ReportBuilderService.empty(version.getParameters()));
            List<String> retyped = schema.retyped(report.getPublishedColumns());
            if (!retyped.isEmpty()) {
                note = "نوع این ستون‌ها عوض شده است؛ نتیجه را بررسی و دوباره منتشر کنید: " + String.join("، ", retyped);
                blocking = true;
            }
        } catch (ReportRunException e) {
            if (!statementIsWrong(e)) {
                return false;
            }
            note = "پس از تغییر فرم‌ها یا پارامترها دیگر اجرا نمی‌شود: " + e.getDetail();
            blocking = true;
        }
        if (blocking != report.isReviewBlocking() || note != null) {
            reports.review(report.getId(), report.getPublishedVersionId(), blocking,
                    note == null || note.length() <= 1000 ? note : note.substring(0, 1000));
        }
        return true;
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
