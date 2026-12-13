package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * The custom rounds raised from an alarm (V70, «صدور لاگ‌شیت برای این تجهیز»), for the alarm's
 * page. One indexed read on {@code idx_log_sheets_source_alarm}, newest first, then only the rounds
 * the viewer may open ({@link LogSheetAccessService#canView}): seeing an alarm does not widen who
 * sees a round, and a round raised for another unit stays that unit's.
 */
@Service
@RequiredArgsConstructor
public class AlarmRaisedRounds {

    /** Newest rounds only; an alarm answered by more than this is an exception worth a report. */
    public static final int LIMIT = 50;

    private final LogSheetRepository logSheetRepository;
    private final LogSheetAccessService accessService;

    @Transactional(readOnly = true)
    public List<LogSheet> visibleFor(Long alarmId) {
        if (alarmId == null) {
            return List.of();
        }
        return logSheetRepository.findBySourceAlarmIdOrderByIdDesc(alarmId, PageRequest.of(0, LIMIT)).stream()
                .filter(accessService::canView)
                .toList();
    }
}
