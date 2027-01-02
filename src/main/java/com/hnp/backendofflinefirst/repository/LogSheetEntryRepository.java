package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LogSheetEntryRepository extends JpaRepository<LogSheetEntry, Long> {

    /** How many assets each of these rounds has, without reading a reading: {@code [logSheetId, count]}. */
    @Query("SELECT e.logSheetId, count(e) FROM LogSheetEntry e WHERE e.logSheetId IN :logSheetIds GROUP BY e.logSheetId")
    List<Object[]> countPerLogSheet(@Param("logSheetIds") java.util.Collection<Long> logSheetIds);

    List<LogSheetEntry> findByLogSheetId(Long logSheetId);

    /**
     * One entry, only if it is on this sheet — the ownership check of the per-asset web save,
     * without reading the sheet's other entries (roadmap §8c).
     */
    Optional<LogSheetEntry> findByIdAndLogSheetId(Long id, Long logSheetId);

    /**
     * The entries of one sheet a web save names. An id from another sheet is simply not returned,
     * which is what makes a body naming a foreign entry write nothing (roadmap §8c).
     */
    List<LogSheetEntry> findByLogSheetIdAndIdInOrderByIdAsc(Long logSheetId, Collection<Long> ids);

    /** One asset's entry on one round, unlocked — a read that decides nothing it then writes. */
    Optional<LogSheetEntry> findFirstByLogSheetIdAndAssetId(Long logSheetId, Long assetId);

    /**
     * One asset's entries on finished rounds, newest reading first — the history an alarm is
     * judged against.
     *
     * <p>Ordered by the round's {@code completed_at}, which is <b>device</b> time: a round
     * finished offline on Thursday and delivered after Friday's sits in Thursday's place, so
     * arrival order cannot clear or raise anything. Then by sheet id and entry id, so two rounds
     * finished in the same millisecond still have one order.
     *
     * <p>Only the round's time and unit come back beside the entry, not the {@code LogSheet}
     * itself: a sheet row carries its frozen schemas as jsonb, and an alarm history of two
     * hundred rounds would otherwise load two hundred copies of them to read two numbers each.
     * Served by {@code idx_log_sheet_entries_asset_id}.
     *
     * @param after exclusive lower bound on {@code completed_at}
     * @return rows of {@code [LogSheetEntry, Long completedAt, Long operationalUnitId]}
     */
    @Query("""
            SELECT e, s.completedAt, s.operationalUnitId
            FROM LogSheetEntry e, LogSheet s
            WHERE s.id = e.logSheetId
              AND e.assetId = :assetId
              AND s.status IN :statuses
              AND s.completedAt IS NOT NULL
              AND s.completedAt > :after
            ORDER BY s.completedAt DESC, s.id DESC, e.id DESC
            """)
    List<Object[]> findFinishedReadingsOfAsset(@Param("assetId") Long assetId,
                                               @Param("statuses") java.util.Collection<LogSheetStatus> statuses,
                                               @Param("after") long after,
                                               Pageable pageable);

    /**
     * Every operational unit that has ever had this asset on one of its rounds.
     *
     * <p>«Which units is this asset related to» has one honest answer in this system: the units
     * responsible for rounds that covered it. Responsibility runs through the log sheet, not
     * through where the asset is installed (docs/hierarchy.md §5).
     */
    @Query("""
            SELECT DISTINCT s.operationalUnitId
            FROM LogSheetEntry e, LogSheet s
            WHERE s.id = e.logSheetId
              AND e.assetId = :assetId
              AND s.operationalUnitId IS NOT NULL
            """)
    List<Long> findUnitIdsWhoseRoundsCoveredAsset(@Param("assetId") Long assetId);

    /**
     * One asset's entry on one sheet, locked for the caller's transaction.
     *
     * <h2>Why the lock</h2>
     *
     * <p>For {@code AttachmentService}'s reference reconciliation, which is a read-modify-write of
     * {@code form_data}. Without it two uploads to the same field can overlap: under READ
     * COMMITTED the second transaction does not see the first's uncommitted row, so it rebuilds
     * the id list without it and its write drops the other's reference. The file stays, nothing
     * names it, and the sheet is back to the state that reconciliation exists to prevent.
     *
     * <p>The web page cannot produce that today — its file input takes one file and disables the
     * button while the upload is in flight — but "the UI does not do it" is not a property of the
     * data, and two tabs or a retried request are enough.
     *
     * <p>Exactly one row is locked and no other path locks entries in a different order, so this
     * cannot deadlock against anything.
     *
     * <h2>Why it is not a scan</h2>
     *
     * <p>The reconciliation used {@code findByLogSheetId(...)} and filtered in Java — every entry
     * of the sheet, up to the 300 ceiling, loaded on every upload and every deletion to find one.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM LogSheetEntry e WHERE e.logSheetId = :logSheetId AND e.assetId = :assetId")
    Optional<LogSheetEntry> lockByLogSheetIdAndAssetId(@Param("logSheetId") Long logSheetId,
                                                       @Param("assetId") Long assetId);

    // -- Management reports ---------------------------------------------------

    /**
     * How far each of these rounds has got: total entries, and how many carry a reading.
     *
     * <p><b>One query for a whole page of sheets</b>, keyed by sheet id — the batch-map pattern
     * from {@code docs/performance.md} §3, not a count per row. The log-sheet list already runs
     * 99 statements at {@code size=250}; adding one per row would have doubled it.
     *
     * <p>{@code maxSeverity IS NOT NULL} is the has-a-reading test, the same one the data-quality
     * report keys off. A sheet is raised with one entry per asset whether or not anybody reaches
     * them, so counting rows would report every round as complete the moment it was generated.
     * Backed by {@code idx_log_sheet_entries_filled}.
     *
     * <p>A sheet with no entries at all is <b>absent</b> from the result rather than returning a
     * zero row; callers read it with {@code getOrDefault}.
     */
    @Query("""
            SELECT e.logSheetId,
                   COUNT(e),
                   SUM(CASE WHEN e.maxSeverity IS NOT NULL THEN 1 ELSE 0 END)
            FROM LogSheetEntry e
            WHERE e.logSheetId IN :sheetIds
            GROUP BY e.logSheetId
            """)
    List<Object[]> countProgressBySheetId(@Param("sheetIds") java.util.Collection<Long> sheetIds);

    // -- Severity backfill ----------------------------------------------------
    // "Has values but was never evaluated": max_severity NULL is deliberately distinct from
    // 'OK', so these are exactly the rows written before the column existed.
    //
    // "Has values" must mean what EntrySeverityEvaluator means by it, or the backfill never
    // finishes. A sheet is raised with one entry per asset and submitted whether or not every
    // asset was reached, so untouched entries hold form_data = '{}' — not SQL NULL. The
    // evaluator treats an empty map as "nothing to judge" and writes max_severity back to NULL,
    // so a predicate of merely `form_data IS NOT NULL` re-selected the identical rows on every
    // single boot: 3,093 rows read, their sheets loaded, their definition snapshots resolved,
    // nothing stamped, and an INFO line claiming otherwise. Native because JPQL cannot express
    // a jsonb comparison, and `jsonb_typeof` also excludes the json literal `null`, which
    // Hibernate would hand the evaluator as a null map.

    @Query(value = """
            SELECT COUNT(*) FROM log_sheet_entries
            WHERE max_severity IS NULL
              AND form_data IS NOT NULL
              AND jsonb_typeof(form_data) = 'object'
              AND form_data <> '{}'::jsonb
            """, nativeQuery = true)
    long countUnevaluatedWithValues();

    @Query(value = """
            SELECT * FROM log_sheet_entries
            WHERE max_severity IS NULL
              AND form_data IS NOT NULL
              AND jsonb_typeof(form_data) = 'object'
              AND form_data <> '{}'::jsonb
            ORDER BY id
            LIMIT :limit
            """, nativeQuery = true)
    List<LogSheetEntry> findUnevaluatedWithValues(@Param("limit") int limit);

    /**
     * Breach counts grouped by severity — for the overview cards.
     *
     * <p>The dashboard only needs two numbers, and fetching rows to count them was both
     * wasteful and <em>wrong</em>: the row query is capped at a page size, so once a period
     * had more breaches than that cap the headline figure silently stopped growing.
     */
    @Query("""
            SELECT e.maxSeverity, COUNT(e)
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND s.status IN (com.hnp.backendofflinefirst.domain.LogSheetStatus.SUBMITTED, com.hnp.backendofflinefirst.domain.LogSheetStatus.APPROVED)
              AND e.maxSeverity IN ('WARNING', 'DANGER')
              AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds)
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            GROUP BY e.maxSeverity
            """)
    List<Object[]> countBreachesBySeverity(@Param("unitIds") java.util.Collection<Long> unitIds,
                                           @Param("from") Long from,
                                           @Param("to") Long to);

    /**
     * The same breach counts for the landing dashboard — but <b>per unit</b>, and windowed on the
     * <b>sheet's</b> {@code created_at} rather than on when the reading was taken.
     *
     * <p>Columns: unit id, severity, count. One statement for every unit on the page, because the
     * alternative is a query per unit on the first page of every login.
     *
     * <p><b>Why a second window rule rather than a reuse of the one above.</b>
     * {@link #countBreachesBySeverity} windows on {@code COALESCE(completed_at, submitted_at)} —
     * "when was this reading recorded" — which is right for the exceptions report, where a
     * reading is the subject. On the dashboard the subject is the <em>round</em>: every other
     * number in a unit's row counts rounds raised in the window, so counting readings by their
     * own clock would put a row's breach figure and its completion figure on different sets of
     * rounds. Two numbers printed side by side that describe different populations are worse than
     * either alone — a reader divides them. {@code docs/reports.md} states this window rule
     * explicitly beside the other two for exactly that reason.
     *
     * <p>Only completed rounds count, naming {@code SUBMITTED} and {@code APPROVED} together:
     * a breach recorded on a round nobody delivered has not been reported to anyone yet, and an
     * approved round's readings are as real as an unapproved one's.
     *
     * <p>Severity is read from the stored {@code max_severity} column, never evaluated here —
     * it is computed at write time against the thresholds frozen into that sheet's snapshot, so
     * re-tuning a class never rewrites history. The predicate matches
     * {@code idx_log_sheet_entries_breaches}, the partial index covering only the
     * WARNING/DANGER rows.
     */
    @Query("""
            SELECT s.operationalUnitId, e.maxSeverity, COUNT(e)
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND s.status IN (com.hnp.backendofflinefirst.domain.LogSheetStatus.SUBMITTED, com.hnp.backendofflinefirst.domain.LogSheetStatus.APPROVED)
              AND e.maxSeverity IN ('WARNING', 'DANGER')
              AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds)
              AND s.createdAt >= :fromAt
              AND s.createdAt < :toAt
            GROUP BY s.operationalUnitId, e.maxSeverity
            """)
    List<Object[]> countBreachesByUnitAndSeverityForSheetsCreatedBetween(
            @Param("unitIds") java.util.Collection<Long> unitIds,
            @Param("fromAt") long fromAt,
            @Param("toAt") long toAt);

    /**
     * Manual-vs-scanned split per unit over submitted work.
     *
     * <p><b>The denominator is entries that actually carry a reading</b>, not every entry on a
     * submitted sheet. A sheet is raised with one entry per asset and submitted whether or not
     * every asset was reached; counting the untouched ones made the rate meaningless — on live
     * data one unit had 94 entries of which 3 held a reading, so a genuinely all-manual round
     * displayed as 2%. An asset the operator never reached is not a scanned reading, it is an
     * absence, and it belongs to the "silent assets" question further down this page.
     *
     * <p>{@code maxSeverity IS NOT NULL} is the has-a-reading test. It is exact rather than
     * approximate: {@code EntrySeverityEvaluator.apply} nulls the column when {@code form_data}
     * is null or empty and always writes at least {@code OK} when it is not, on every path that
     * mutates form data (gotcha #48), and {@code EntrySeverityBackfillRunner} stamps legacy
     * rows at startup. Verified against live data with zero disagreement in either direction.
     *
     * <p>A null entrySource on a filled entry predates the field and is counted as scanned
     * rather than manual: treating unknown as manual would invent a data-quality problem out of
     * old rows.
     */
    @Query("""
            SELECT s.operationalUnitId,
                   COUNT(e),
                   SUM(CASE WHEN e.entrySource = com.hnp.backendofflinefirst.domain.LogSheetEntrySource.PWA_MANUAL
                            THEN 1 ELSE 0 END)
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND s.status IN (com.hnp.backendofflinefirst.domain.LogSheetStatus.SUBMITTED, com.hnp.backendofflinefirst.domain.LogSheetStatus.APPROVED)
              AND e.maxSeverity IS NOT NULL
              AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds)
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            GROUP BY s.operationalUnitId
            """)
    List<Object[]> entrySourceSplitByUnit(@Param("unitIds") java.util.Collection<Long> unitIds,
                                          @Param("from") Long from,
                                          @Param("to") Long to);

    /**
     * Most recent submitted reading timestamp per asset, for the silent-asset report.
     *
     * <p>Only entries that <b>carry a reading</b> count. Appearing on a submitted sheet is not
     * the same as having been inspected: without this filter an asset the operator skipped
     * looked freshly read, which is the one error this report must never make — it exists to
     * surface equipment nobody has actually looked at.
     */
    @Query("""
            SELECT e.assetId, MAX(COALESCE(s.completedAt, s.submittedAt))
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND s.status IN (com.hnp.backendofflinefirst.domain.LogSheetStatus.SUBMITTED, com.hnp.backendofflinefirst.domain.LogSheetStatus.APPROVED)
              AND e.maxSeverity IS NOT NULL
              AND e.assetId IN :assetIds
            GROUP BY e.assetId
            """)
    List<Object[]> lastSubmittedReadingPerAsset(@Param("assetIds") java.util.Collection<Long> assetIds);

    /**
     * Entries whose stored severity says they breached a range.
     *
     * <p>Reads the denormalised {@code max_severity} written at save time rather than
     * re-evaluating {@code form_data} — that is the whole point of storing it, and it is what
     * makes this cheap enough for an external job to poll. Hits
     * {@code idx_log_sheet_entries_breaches}.
     *
     * <p>{@code dangerOnly} is passed as a boolean rather than building two queries so the
     * caller cannot accidentally use a different scope predicate for the two cases.
     *
     * <p>Returns {@code [entry, sheetId]}, not the sheet: a sheet carries its frozen schema
     * (about 17 KB on the measurement database), and selecting it beside every entry sent that
     * schema once per breached entry — 170 MB for the 10,000-entry Excel file, 2.4 s on the wire
     * alone. The caller loads each distinct sheet once (docs/performance.md §4k).
     */
    @Query("""
            SELECT e, s.id FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND s.status IN (com.hnp.backendofflinefirst.domain.LogSheetStatus.SUBMITTED, com.hnp.backendofflinefirst.domain.LogSheetStatus.APPROVED)
              AND (e.maxSeverity = 'DANGER' OR (:dangerOnly = FALSE AND e.maxSeverity = 'WARNING'))
              AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds)
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            ORDER BY CASE WHEN e.maxSeverity = 'DANGER' THEN 0 ELSE 1 END,
                     COALESCE(s.completedAt, s.submittedAt) DESC, e.id DESC
            """)
    List<Object[]> findBreachedEntries(@Param("unitIds") java.util.Collection<Long> unitIds,
                                       @Param("from") Long from,
                                       @Param("to") Long to,
                                       @Param("dangerOnly") boolean dangerOnly,
                                       Pageable pageable);

    /**
     * The ids of {@link #findBreachedEntries}, same filter and same order, for the Excel file: the
     * file may hold 200,000 readings, and it reads them — and the frozen schema of each one's
     * round — a few hundred at a time from this list instead of all at once.
     */
    @Query("""
            SELECT e.id FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND s.status IN (com.hnp.backendofflinefirst.domain.LogSheetStatus.SUBMITTED, com.hnp.backendofflinefirst.domain.LogSheetStatus.APPROVED)
              AND (e.maxSeverity = 'DANGER' OR (:dangerOnly = FALSE AND e.maxSeverity = 'WARNING'))
              AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds)
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            ORDER BY CASE WHEN e.maxSeverity = 'DANGER' THEN 0 ELSE 1 END,
                     COALESCE(s.completedAt, s.submittedAt) DESC, e.id DESC
            """)
    List<Long> findBreachedEntryIds(@Param("unitIds") java.util.Collection<Long> unitIds,
                                    @Param("from") Long from,
                                    @Param("to") Long to,
                                    @Param("dangerOnly") boolean dangerOnly,
                                    Pageable pageable);

    /**
     * How many breached entries the same filter matches, for the pager.
     *
     * <p>Counts <em>entries</em>, not report lines: one entry breaching two parameters renders
     * as two lines, so the displayed row count for a page can exceed the page size. Paging on
     * the entry is what keeps the query indexed and the page boundaries stable — pretending to
     * page the expanded lines would mean fetching everything just to know where page 2 starts.
     */
    @Query("""
            SELECT COUNT(e) FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND s.status IN (com.hnp.backendofflinefirst.domain.LogSheetStatus.SUBMITTED, com.hnp.backendofflinefirst.domain.LogSheetStatus.APPROVED)
              AND (e.maxSeverity = 'DANGER' OR (:dangerOnly = FALSE AND e.maxSeverity = 'WARNING'))
              AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds)
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            """)
    long countBreachedEntries(@Param("unitIds") java.util.Collection<Long> unitIds,
                              @Param("from") Long from,
                              @Param("to") Long to,
                              @Param("dangerOnly") boolean dangerOnly);
    boolean existsByAssetId(Long assetId);

    @Query(value = """
            SELECT e.id, s.id, COALESCE(s.completedAt, s.submittedAt), s.templateName, s.operatorName, e.formData
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND e.assetId = :assetId
              AND s.status IN :statuses
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            ORDER BY COALESCE(s.completedAt, s.submittedAt) DESC
            """,
            countQuery = """
            SELECT COUNT(e) FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND e.assetId = :assetId
              AND s.status IN :statuses
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            """)
    Page<Object[]> findSubmittedReadingRowsByAssetId(@Param("assetId") Long assetId,
                                                       @Param("statuses") java.util.Collection<LogSheetStatus> statuses,
                                                       @Param("from") Long from,
                                                       @Param("to") Long to,
                                                       Pageable pageable);

    /**
     * The same window as {@link #findSubmittedReadingRowsByAssetId}, limited to entries that
     * stored a real value for one parameter. The page and its count both use this predicate:
     * paging every round of the asset and then dropping the ones without the key leaves an
     * empty table that still has a page per round.
     *
     * <p>A missing key, JSON null, a blank string and the text {@code null} are not values.
     * {@code jsonb_extract_path_text} is case-sensitive, matching the history's own key match.
     */
    @Query(value = """
            SELECT e.id, s.id, COALESCE(s.completedAt, s.submittedAt), s.templateName, s.operatorName, e.formData
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND e.assetId = :assetId
              AND s.status IN :statuses
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
              AND function('jsonb_extract_path_text', e.formData, :fieldKey) IS NOT NULL
              AND function('btrim', function('jsonb_extract_path_text', e.formData, :fieldKey)) <> ''
              AND function('jsonb_extract_path_text', e.formData, :fieldKey) <> 'null'
            ORDER BY COALESCE(s.completedAt, s.submittedAt) DESC
            """,
            countQuery = """
            SELECT COUNT(e) FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND e.assetId = :assetId
              AND s.status IN :statuses
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
              AND function('jsonb_extract_path_text', e.formData, :fieldKey) IS NOT NULL
              AND function('btrim', function('jsonb_extract_path_text', e.formData, :fieldKey)) <> ''
              AND function('jsonb_extract_path_text', e.formData, :fieldKey) <> 'null'
            """)
    Page<Object[]> findSubmittedReadingsForField(@Param("assetId") Long assetId,
                                                  @Param("statuses") java.util.Collection<LogSheetStatus> statuses,
                                                  @Param("from") Long from,
                                                  @Param("to") Long to,
                                                  @Param("fieldKey") String fieldKey,
                                                  Pageable pageable);

    /**
     * The rows of {@link #findSubmittedReadingRowsByAssetId} for chosen entries — a page of the
     * merged round-and-filing history picks its entries first ({@code FormParameterReadingRepository
     * .findHistoryOccasions}) and reads them here, one statement.
     */
    @Query("""
            SELECT e.id, s.id, COALESCE(s.completedAt, s.submittedAt), s.templateName, s.operatorName, e.formData, e.classId
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND e.id IN :entryIds
            """)
    List<Object[]> findReadingRowsByEntryIds(@Param("entryIds") java.util.Collection<Long> entryIds);

    @Query("""
            SELECT e.id, s.id, COALESCE(s.completedAt, s.submittedAt), s.templateName, s.operatorName, e.formData, e.classId,
                   e.breachCauses
            FROM LogSheetEntry e, LogSheet s
            WHERE e.logSheetId = s.id
              AND e.assetId = :assetId
              AND s.status IN :statuses
              AND (:from IS NULL OR COALESCE(s.completedAt, s.submittedAt) >= :from)
              AND (:to IS NULL OR COALESCE(s.completedAt, s.submittedAt) <= :to)
            ORDER BY COALESCE(s.completedAt, s.submittedAt) ASC
            """)
    List<Object[]> findSubmittedReadingRowsByAssetIdAsc(@Param("assetId") Long assetId,
                                                         @Param("statuses") java.util.Collection<LogSheetStatus> statuses,
                                                         @Param("from") Long from,
                                                         @Param("to") Long to);

    /**
     * The newest finished numeric answer of this asset and parameter strictly before {@code before}.
     * {@code excludeEntryId} of {@code -1} excludes nothing. One indexed lookup, not a scan of the plant.
     */
    @Query(value = """
            SELECT k.key, sheet.value_text, sheet.read_at, f.value_text, f.numeric_value, f.read_at
              FROM unnest(CAST(:keys AS text[])) k(key)
              LEFT JOIN LATERAL (
                  SELECT e.form_data ->> k.key AS value_text, e.accepted_at AS read_at
                    FROM log_sheet_entries e
                   WHERE e.asset_id = :assetId AND e.accepted_at < :before
                     AND e.id <> :excludeEntryId AND jsonb_typeof(e.form_data) = 'object'
                     AND e.form_data <> CAST('{}' AS jsonb) AND btrim(e.form_data ->> k.key) <> ''
                   ORDER BY e.accepted_at DESC, e.log_sheet_id DESC LIMIT 1
              ) sheet ON true
              LEFT JOIN LATERAL (
                  SELECT r.value_text, r.numeric_value, r.read_at FROM form_parameter_readings r
                   WHERE r.asset_id = :assetId AND lower(r.field_key) = lower(k.key)
                     AND r.active AND r.read_at < :before AND r.form_submission_id <> :excludeSubmissionId
                   ORDER BY r.read_at DESC, r.id DESC LIMIT 1
              ) f ON true
            """, nativeQuery = true)
    List<Object[]> findPreviousAcceptedNumbers(@Param("assetId") Long assetId,
                                              @Param("keys") String[] keys,
                                              @Param("before") long before,
                                              @Param("excludeEntryId") long excludeEntryId,
                                              @Param("excludeSubmissionId") long excludeSubmissionId);

    /**
     * The newest simple answer of each parameter on each of these assets, taken from the last
     * thirty finished rounds of that asset. {@code excludeSheetId} of {@code -1} excludes nothing.
     * One window for the assets on the page, not a scan of every reading the plant has stored.
     * A parameter that was not answered inside those thirty rounds is absent.
     */
    @Query(value = """
            WITH recent AS (
                SELECT ids.asset_id, recent_entry.*
                  FROM unnest(CAST(:assetIds AS bigint[])) ids(asset_id)
                  CROSS JOIN LATERAL (
                      SELECT e.form_data, e.accepted_at AS completed_at, e.log_sheet_id AS sheet_id
                        FROM log_sheet_entries e
                       WHERE e.asset_id = ids.asset_id AND e.accepted_at < :before
                         AND e.log_sheet_id <> :excludeSheetId
                         AND jsonb_typeof(e.form_data) = 'object'
                         AND e.form_data <> CAST('{}' AS jsonb)
                       ORDER BY e.accepted_at DESC, e.log_sheet_id DESC LIMIT 30
                  ) recent_entry
            )
            SELECT picked.asset_id, picked.field_key, picked.value_text, picked.read_at
              FROM (
                SELECT r.asset_id,
                       kv.key AS field_key,
                       kv.value AS value_text,
                       r.completed_at AS read_at,
                       row_number() OVER (
                           PARTITION BY r.asset_id, lower(kv.key)
                           ORDER BY r.completed_at DESC, r.sheet_id DESC
                       ) AS pick
                  FROM recent r
                  CROSS JOIN LATERAL jsonb_each_text(r.form_data) kv
                 WHERE kv.value IS NOT NULL
                   AND btrim(kv.value) <> ''
                   AND kv.value <> 'null'
              ) picked
             WHERE picked.pick = 1
            """, nativeQuery = true)
    List<Object[]> findRecentAcceptedAnswers(@Param("assetIds") Long[] assetIds,
                                             @Param("before") long before,
                                             @Param("excludeSheetId") long excludeSheetId);

    boolean existsByLogSheetIdAndAssetId(Long logSheetId, Long assetId);

    /** Whether the round names an asset of this class — the read check of a class's reference documents. */
    boolean existsByLogSheetIdAndClassId(Long logSheetId, Long classId);

    /**
     * The asset card's history (V57): the last {@code perAsset} accepted rounds of each asset,
     * newest first, read through {@code idx_entries_accepted_history} — one bounded index scan
     * per asset, never a scan of the asset's whole history.
     *
     * <p>{@code (beforeAt, beforeSheetId)} is a keyset cursor: only rounds strictly older than
     * that pair are returned, so a page never repeats or skips a round accepted at the same
     * instant as the last one shown. {@code Long.MAX_VALUE, Long.MAX_VALUE} starts at the newest.
     * {@code excludeSheetId} drops the round being filled, so its own answers are not history.
     *
     * <p>Columns: asset id, log sheet id, accepted at, form data as text, max severity, breached
     * field keys as text.
     */
    @Query(value = """
            SELECT ids.asset_id, r.log_sheet_id, r.accepted_at, CAST(r.form_data AS text),
                   r.max_severity, CAST(r.breached_fields AS text)
              FROM unnest(CAST(:assetIds AS bigint[])) ids(asset_id)
              CROSS JOIN LATERAL (
                  SELECT e.log_sheet_id, e.accepted_at, e.form_data, e.max_severity, e.breached_fields
                    FROM log_sheet_entries e
                   WHERE e.asset_id = ids.asset_id
                     AND e.accepted_at IS NOT NULL
                     AND jsonb_typeof(e.form_data) = 'object'
                     AND e.form_data <> CAST('{}' AS jsonb)
                     AND (e.accepted_at, e.log_sheet_id) < (:beforeAt, :beforeSheetId)
                     AND e.log_sheet_id <> :excludeSheetId
                   ORDER BY e.accepted_at DESC, e.log_sheet_id DESC
                   LIMIT :perAsset
              ) r
             ORDER BY ids.asset_id, r.accepted_at DESC, r.log_sheet_id DESC
            """, nativeQuery = true)
    List<Object[]> findRecentAcceptedRounds(@Param("assetIds") Long[] assetIds,
                                            @Param("beforeAt") long beforeAt,
                                            @Param("beforeSheetId") long beforeSheetId,
                                            @Param("excludeSheetId") long excludeSheetId,
                                            @Param("perAsset") int perAsset);

    @Query("SELECT e.logSheetId FROM LogSheetEntry e WHERE e.id = :id")
    Optional<Long> findLogSheetIdOf(@Param("id") Long id);

    /** A fingerprint of one reading: its values and whose they are. The same reading back again has the same one. */
    @Query(value = """
            SELECT encode(sha256(convert_to(concat_ws('|', CAST(e.form_data AS text), e.filled_by_user_id), 'UTF8')), 'hex')
              FROM log_sheet_entries e WHERE e.id = :id
            """, nativeQuery = true)
    String contentDigest(@Param("id") Long id);

    /** The same for a whole round: its own answers and every asset's reading. */
    @Query(value = """
            SELECT encode(sha256(convert_to(concat_ws('|', CAST(s.sheet_form_data AS text),
                       (SELECT string_agg(concat_ws('|', e.id, CAST(e.form_data AS text), e.filled_by_user_id), '|' ORDER BY e.id)
                          FROM log_sheet_entries e WHERE e.log_sheet_id = s.id)), 'UTF8')), 'hex')
              FROM log_sheets s WHERE s.id = :logSheetId
            """, nativeQuery = true)
    String contentDigestOfRound(@Param("logSheetId") Long logSheetId);

    /** When any reading of the round last changed; null for a round without assets. */
    @Query("SELECT MAX(e.updatedAt) FROM LogSheetEntry e WHERE e.logSheetId = :logSheetId")
    Long findLastChange(@Param("logSheetId") Long logSheetId);
}
