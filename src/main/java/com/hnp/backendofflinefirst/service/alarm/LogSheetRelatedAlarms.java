package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Alarms a log-sheet page may show beside its NFC faults.
 *
 * <p>Two indexed lookups — {@code alarms.log_sheet_id} and {@code alarm_events.log_sheet_id} —
 * then the matching alarm rows by id. The page never scans the alarm tables.
 */
@Service
@RequiredArgsConstructor
public class LogSheetRelatedAlarms {

    /** Newest ids only. A round that raised more than this still opens each alarm from the queue. */
    public static final int LIMIT = 50;

    private final AlarmRepository alarms;

    @Transactional(readOnly = true)
    public List<Alarm> forSheet(long sheetId) {
        return inOrder(alarms.findIdsRelatedToLogSheet(sheetId, LIMIT));
    }

    /**
     * The same for a form filing's page (2026-12-12): the alarms whose newest evidence is this
     * filing, or whose history names it (V66). Two indexed lookups, then the rows by id.
     */
    @Transactional(readOnly = true)
    public List<Alarm> forFormSubmission(long submissionId) {
        return inOrder(alarms.findIdsRelatedToFormSubmission(submissionId, LIMIT));
    }

    private List<Alarm> inOrder(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Alarm> byId = alarms.findAllById(ids).stream()
                .collect(Collectors.toMap(Alarm::getId, Function.identity()));
        List<Alarm> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            Alarm alarm = byId.get(id);
            if (alarm != null) {
                ordered.add(alarm);
            }
        }
        return ordered;
    }
}
