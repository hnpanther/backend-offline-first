package com.hnp.backendofflinefirst.excuse.repository;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.excuse.entity.LogSheetExcuse;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LogSheetExcuseRepository extends JpaRepository<LogSheetExcuse, Long> {

    /** The round's current excuse: at most one is not withdrawn ({@code ux_excuses_current}). */
    Optional<LogSheetExcuse> findFirstByLogSheetIdAndStateNot(Long logSheetId, ExcuseState state);

    @Query("SELECT e.logSheetId FROM LogSheetExcuse e WHERE e.id = :id")
    Optional<Long> findLogSheetId(@Param("id") Long id);

    List<LogSheetExcuse> findByLogSheetIdOrderByIdDesc(Long logSheetId);

    Optional<LogSheetExcuse> findFirstByClientActionId(String clientActionId);
}
