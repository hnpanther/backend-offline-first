package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.LogSheetEntryRevision;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface LogSheetEntryRevisionRepository extends JpaRepository<LogSheetEntryRevision, Long> {

    /**
     * One entry's superseded values, oldest first.
     *
     * <p>Ordered by {@code id}, not by {@code superseded_at}. The identity column is monotonic
     * within the table, whereas two writes in the same millisecond — a web save that replaces
     * several entries at once — would tie on the timestamp and render in an arbitrary order.
     */
    List<LogSheetEntryRevision> findByLogSheetEntryIdOrderByIdAsc(Long logSheetEntryId);

    /**
     * Every superseded value on one sheet, in one query.
     *
     * <p>The detail page renders a history section per asset; asking per entry would be one
     * query per row on a page that can carry 300 of them. Same batch-map pattern as the rest of
     * the panel — see {@code docs/performance.md} §3.
     */
    List<LogSheetEntryRevision> findByLogSheetIdOrderByIdAsc(Long logSheetId);

    long countByLogSheetId(Long logSheetId);

    List<LogSheetEntryRevision> findByLogSheetEntryIdInOrderByIdAsc(Collection<Long> logSheetEntryIds);

    /** The readings of one round that a supervisor's decision took off their asset (V87). */
    @Query("SELECT r FROM LogSheetEntryRevision r WHERE r.logSheetId = :sheetId AND r.id IN "
            + "(SELECT d.removedRevisionId FROM LogSheetReadingDecision d WHERE d.logSheetId = :sheetId)")
    List<LogSheetEntryRevision> findSetAsideOnSheet(@Param("sheetId") Long sheetId);

    /** As {@link #findSetAsideOnSheet}, for one asset of it. */
    @Query("SELECT r FROM LogSheetEntryRevision r WHERE r.logSheetEntryId = :entryId AND r.id IN "
            + "(SELECT d.removedRevisionId FROM LogSheetReadingDecision d WHERE d.logSheetEntryId = :entryId)")
    List<LogSheetEntryRevision> findSetAsideOfEntry(@Param("entryId") Long entryId);
}
