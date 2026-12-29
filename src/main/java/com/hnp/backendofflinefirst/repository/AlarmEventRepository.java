package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AlarmEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface AlarmEventRepository extends JpaRepository<AlarmEvent, Long> {

    List<AlarmEvent> findByAlarmIdOrderByOccurredAtAscIdAsc(Long alarmId);

    /** What one round did to these alarms, through the partial index on {@code log_sheet_id} (V61). */
    List<AlarmEvent> findByLogSheetIdAndAlarmIdInOrderByIdAsc(Long logSheetId, Collection<Long> alarmIds);

    /** The same for a form filing (V66). */
    List<AlarmEvent> findByFormSubmissionIdAndAlarmIdInOrderByIdAsc(Long formSubmissionId, Collection<Long> alarmIds);
}
