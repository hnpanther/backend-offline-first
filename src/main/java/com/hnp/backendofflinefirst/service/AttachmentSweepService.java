package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.dto.AttachmentSweepProgress;
import com.hnp.backendofflinefirst.logging.BusinessEventLogger;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Deletes attachment files that no database row refers to.
 *
 * <h2>Why orphans exist at all</h2>
 * The row is the source of truth and the file is a satellite, so anything that removes a row
 * without going through {@link AttachmentService#delete} leaves the bytes behind:
 * <ul>
 *   <li><b>A deleted log sheet.</b> {@code attachments.log_sheet_id} is {@code ON DELETE
 *       CASCADE}, so the rows vanish inside the database and nothing ever tells the filesystem.
 *       This is the common case.</li>
 *   <li><b>A crash mid-upload.</b> {@link AttachmentStorageService#store} writes the file before
 *       the transaction commits; if the process dies in between, the file exists and the row
 *       never will.</li>
 *   <li><b>A database restore to an earlier point.</b> Rows go back in time, files do not.</li>
 * </ul>
 * None of these are errors to prevent — they are the normal cost of keeping bytes out of the
 * database, and this job is the other half of that trade.
 *
 * <h2>The grace period is the whole safety design</h2>
 * A file younger than {@code app.attachments.sweep.grace-hours} is <b>never</b> deleted, even
 * with no row. Between {@code store()} writing the bytes and the transaction committing there
 * is a window where a perfectly good upload looks exactly like an orphan; a sweep running in
 * that window would delete a file an operator had just captured, and the row would then point
 * at nothing. Twenty-four hours is enormously more than that window needs, which is the point —
 * the cost of waiting is some dead bytes for a day, and the cost of being wrong is lost
 * evidence.
 *
 * <p>The reverse case — a row whose file is missing — is <b>counted and reported, never
 * repaired</b>. Deleting those rows would erase the only remaining record that something was
 * lost, exactly when an administrator most needs to know.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttachmentSweepService {

    /** Keys are checked against the database in batches of this size rather than one by one. */
    private static final int LOOKUP_BATCH = 500;

    private final AttachmentRepository attachmentRepository;
    private final AttachmentStorageService storageService;
    private final AttachmentService attachmentService;

    @Value("${app.attachments.reclaim-grace-days:7}")
    private int reclaimGraceDays;
    private final BusinessEventLogger businessEventLogger;

    @Value("${app.attachments.sweep.grace-hours:24}")
    private int graceHours;

    @Value("${app.attachments.sweep.enabled:true}")
    private boolean scheduledSweepEnabled;

    private final AtomicReference<AttachmentSweepProgress> progress =
            new AtomicReference<>(AttachmentSweepProgress.idle());

    private final ExecutorService sweepExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "attachment-sweep");
        t.setDaemon(true);
        return t;
    });

    public AttachmentSweepProgress getProgress() {
        return progress.get();
    }

    public boolean isRunning() {
        return progress.get().isRunning();
    }

    public int getGraceHours() {
        return graceHours;
    }

    /**
     * Counts what a sweep would remove, without removing anything.
     *
     * <p>Surfaced on the Settings page so an administrator can see whether running it is worth
     * anything before starting a job that walks the whole storage root.
     */
    public SweepEstimate estimate() {
        Counters counters = new Counters();
        try {
            scan(counters, false, null);
        } catch (IOException e) {
            log.warn("Attachment sweep estimate failed: {}", e.getMessage());
        }
        return new SweepEstimate(counters.scanned, counters.orphans, counters.orphanBytes,
                counters.youngOrphans, countRowsWithMissingFiles());
    }

    /**
     * Rows pointing at a file that is not on disk. Reported for attention, never auto-fixed.
     *
     * <p>Paged rather than {@code findAll()}. This runs on every sweep and every time an
     * administrator opens the Settings page, and it grows with the number of photos the plant has
     * ever taken — the one table here guaranteed to keep growing. Reading it whole to count a
     * subset is the same mistake that cost this application an {@code OutOfMemoryError} once
     * already; only the keys are fetched, and only a page at a time.
     */
    public long countRowsWithMissingFiles() {
        long missing = 0;
        Page<String> page = attachmentRepository.findAllStorageKeys(PageRequest.of(0, LOOKUP_BATCH));
        while (true) {
            // The page as one question, not one per row: an object store answers it with a listing
            // per day folder (performance.md §4l).
            Set<String> present = storageService.existing(
                    page.getContent().stream().filter(java.util.Objects::nonNull).toList());
            for (String key : page.getContent()) {
                if (key == null || !present.contains(key)) {
                    missing++;
                }
            }
            if (!page.hasNext()) {
                return missing;
            }
            page = attachmentRepository.findAllStorageKeys(page.nextPageable());
        }
    }

    /** Starts a sweep on the background executor. Only one may run at a time. */
    public void startSweep() {
        if (!tryStartSweep()) {
            throw new IllegalStateException("An attachment sweep is already running.");
        }
    }

    /**
     * The one way a sweep starts, manual or scheduled (issue B-14). The check and the claim are
     * one {@code synchronized} step, so a manual start at the same moment as the 02:00 run cannot
     * both see {@code isRunning() == false} and walk the same root twice at once.
     *
     * @return {@code false} when a sweep was already running and nothing was started
     */
    private synchronized boolean tryStartSweep() {
        if (isRunning()) {
            return false;
        }
        progress.set(AttachmentSweepProgress.running(graceHours));
        // runSweep catches and logs its own failures: an exception thrown inside a submitted
        // task is kept in the Future and logged by nobody.
        sweepExecutor.submit(this::runSweep);
        return true;
    }

    public void requestCancel() {
        AttachmentSweepProgress current = progress.get();
        if (!current.isRunning()) {
            throw new IllegalStateException("No attachment sweep is running.");
        }
        current.getCancelRequested().set(true);
    }

    /**
     * Scheduled run — a cron expression, not a fixed delay.
     *
     * <p>A fixed delay would pin the sweep to whenever the server last restarted: restart at
     * 15:40 on a Tuesday and every future pass runs at 15:40, in the middle of a shift, walking
     * the whole storage root while operators are submitting. A cron lets it be pinned to a quiet
     * hour and stay there across restarts. The default is 02:00 local time.
     *
     * <p>The zone is explicit because "midnight" is meaningless otherwise — a server running in
     * UTC would sweep at 03:30 Tehran time, which is nobody's idea of overnight.
     *
     * <p>Enabled by default because orphans accumulate silently — nobody notices a slowly filling
     * disk until it is full. Safe to leave on: the grace period means a scheduled pass can only
     * ever touch files that have been unreferenced for a full day.
     *
     * <p><b>It only starts the sweep</b> (issue B-14). The walk runs on {@code sweepExecutor},
     * the same thread a manual run uses, never on the scheduler's single shared thread — which
     * would otherwise generate and expire no log sheet for as long as the walk takes.
     */
    @Scheduled(cron = "${app.attachments.sweep.cron:0 0 2 * * *}",
            zone = "${app.attachments.sweep.zone:Asia/Tehran}")
    public void scheduledSweep() {
        if (!scheduledSweepEnabled) {
            return;
        }
        if (!tryStartSweep()) {
            log.info("Scheduled attachment sweep skipped: a sweep is already running.");
        }
    }

    /** Interrupts a running sweep at shutdown; it deletes file by file, so the next run continues. */
    @PreDestroy
    void shutdown() {
        sweepExecutor.shutdownNow();
    }

    private void runSweep() {
        AttachmentSweepProgress current = progress.get();
        Counters counters = new Counters();
        try {
            long cutoff = System.currentTimeMillis() - java.time.Duration.ofDays(Math.max(1, reclaimGraceDays)).toMillis();
            for (var candidate : attachmentRepository.expiredQuarantine(cutoff, PageRequest.of(0, LOOKUP_BATCH))) {
                if (current.getCancelRequested().get()) break;
                attachmentService.reviewExpiredAttachment(candidate.getLogSheetId(), candidate.getId(), cutoff);
            }
            // Stage photographs a verifier took and never recorded a use for (V75): owned by a
            // lookup, claimed by nothing, older than the grace period.
            long unclaimedCutoff = System.currentTimeMillis() - java.time.Duration.ofHours(Math.max(1, graceHours)).toMillis();
            while (!current.getCancelRequested().get()
                    && attachmentService.purgeUnclaimedVerificationFiles(unclaimedCutoff, LOOKUP_BATCH) == LOOKUP_BATCH) {
                // the next page
            }
            scan(counters, true, current);
            counters.missingRows = countRowsWithMissingFiles();

            if (counters.deleted > 0) {
                storageService.pruneEmptyDirectories();
            }

            AttachmentSweepProgress withCounts = current.withCounts(
                    counters.scanned, counters.deleted, counters.reclaimedBytes, counters.missingRows);

            if (current.getCancelRequested().get()) {
                progress.set(AttachmentSweepProgress.cancelled(withCounts));
                return;
            }
            progress.set(AttachmentSweepProgress.completed(withCounts));

            if (counters.deleted > 0 || counters.missingRows > 0) {
                log.info("Attachment sweep: scanned={} deleted={} reclaimedBytes={} rowsMissingFile={}",
                        counters.scanned, counters.deleted, counters.reclaimedBytes, counters.missingRows);
                businessEventLogger.schedulerRun("attachment-sweep-completed", (int) counters.deleted);
            }
        } catch (Exception e) {
            log.error("Attachment sweep failed", e);
            progress.set(AttachmentSweepProgress.failed(
                    current.withCounts(counters.scanned, counters.deleted,
                            counters.reclaimedBytes, counters.missingRows),
                    e.getMessage()));
        }
    }

    /**
     * Walks the storage root, batching the "does a row reference this key?" question.
     *
     * <p>Batching matters at scale: a year of a 50-asset daily sheet is a six-figure file count,
     * and one query per file would be a six-figure round trip. Files are buffered up to
     * {@link #LOOKUP_BATCH} and resolved with a single {@code IN} query.
     */
    private void scan(Counters counters, boolean delete, AttachmentSweepProgress current)
            throws IOException {
        long cutoff = System.currentTimeMillis() - graceHours * 3_600_000L;
        List<AttachmentStorageService.StoredFile> batch = new ArrayList<>(LOOKUP_BATCH);
        List<AttachmentStorageService.StoredFile> youngBatch = new ArrayList<>(LOOKUP_BATCH);

        storageService.forEachStoredFile(file -> {
            if (current != null && current.getCancelRequested().get()) {
                return false;
            }
            counters.scanned++;
            // Too young to judge: it may belong to an upload whose transaction has not committed.
            // Still counted (for reporting only) so the page cannot show a reassuring zero while
            // dead files sit on the disk waiting to become eligible.
            if (file.lastModifiedMs() > cutoff) {
                youngBatch.add(file);
                if (youngBatch.size() >= LOOKUP_BATCH) {
                    counters.youngOrphans += countUnreferenced(youngBatch);
                    youngBatch.clear();
                }
                return true;
            }
            batch.add(file);
            if (batch.size() >= LOOKUP_BATCH) {
                processBatch(batch, counters, delete);
                batch.clear();
            }
            return true;
        });
        if (!batch.isEmpty()) {
            processBatch(batch, counters, delete);
        }
        if (!youngBatch.isEmpty()) {
            counters.youngOrphans += countUnreferenced(youngBatch);
        }
    }

    /** How many of these files no row references. Never deletes — reporting only. */
    private long countUnreferenced(List<AttachmentStorageService.StoredFile> batch) {
        Set<String> keys = new HashSet<>();
        for (AttachmentStorageService.StoredFile f : batch) {
            keys.add(f.storageKey());
        }
        Set<String> referenced = new HashSet<>(attachmentRepository.findStorageKeysIn(keys));
        return batch.stream().filter(f -> !referenced.contains(f.storageKey())).count();
    }

    private void processBatch(List<AttachmentStorageService.StoredFile> batch, Counters counters,
                              boolean delete) {
        Set<String> keys = new HashSet<>();
        for (AttachmentStorageService.StoredFile f : batch) {
            keys.add(f.storageKey());
        }
        Set<String> referenced = new HashSet<>(attachmentRepository.findStorageKeysIn(keys));

        for (AttachmentStorageService.StoredFile f : batch) {
            if (referenced.contains(f.storageKey())) {
                continue;
            }
            counters.orphans++;
            counters.orphanBytes += f.sizeBytes();
            if (delete) {
                storageService.delete(f.storageKey());
                counters.deleted++;
                counters.reclaimedBytes += f.sizeBytes();
            }
        }
    }

    /**
     * What a sweep would do, for the Settings page.
     *
     * @param orphanCount files with no row that are past the grace period — what a sweep run
     *        right now would delete
     * @param youngOrphanCount files with no row that are still inside the grace period. Reported
     *        separately so the page does not show a reassuring zero while dead files are sitting
     *        on the disk; they simply are not eligible yet.
     */
    public record SweepEstimate(long scannedCount, long orphanCount, long orphanBytes,
                                long youngOrphanCount, long rowsWithMissingFile) {}

    private static final class Counters {
        long scanned;
        long orphans;
        long orphanBytes;
        long deleted;
        long reclaimedBytes;
        long missingRows;
        long youngOrphans;
    }
}
