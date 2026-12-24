package com.hnp.backendofflinefirst.excuse.repository;

import com.hnp.backendofflinefirst.excuse.entity.LogSheetExcuseEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LogSheetExcuseEventRepository extends JpaRepository<LogSheetExcuseEvent, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM LogSheetExcuseEvent e WHERE e.id = :id")
    Optional<LogSheetExcuseEvent> lockById(@Param("id") Long id);

    /** Events that may still have rounds to excuse: in force now, or over only recently. */
    @Query("SELECT e.id FROM LogSheetExcuseEvent e WHERE e.cancelledAt IS NULL AND e.fromAt <= :now AND e.toAt >= :since")
    List<Long> findIdsToApply(@Param("now") long now, @Param("since") long since);

    /** The event that holds back a scheduled round of this unit at this moment, the oldest first. */
    @Query("""
            SELECT e.id FROM LogSheetExcuseEvent e
             WHERE e.cancelledAt IS NULL AND e.suspendGeneration = true
               AND e.fromAt <= :at AND e.toAt >= :at AND :unitId MEMBER OF e.unitIds
             ORDER BY e.id
            """)
    List<Long> findSuspending(@Param("unitId") Long unitId, @Param("at") long at);
}
