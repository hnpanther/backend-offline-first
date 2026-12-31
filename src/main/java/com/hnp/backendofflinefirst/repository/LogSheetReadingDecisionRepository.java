package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface LogSheetReadingDecisionRepository extends JpaRepository<LogSheetReadingDecision, Long> {

    /** Every decision about one round's readings, newest first, in one query. */
    List<LogSheetReadingDecision> findByLogSheetIdOrderByIdDesc(Long logSheetId);

    List<LogSheetReadingDecision> findByLogSheetEntryIdOrderByIdDesc(Long logSheetEntryId);

    List<LogSheetReadingDecision> findByLogSheetIdInOrderByIdDesc(Collection<Long> logSheetIds);
}
