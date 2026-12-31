package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AlarmEvent;
import com.hnp.backendofflinefirst.repository.AlarmEvaluationRequestRepository;
import com.hnp.backendofflinefirst.repository.AlarmEventRepository;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Alarms a log-sheet page may show beside its NFC faults, each with what the round did to it.
 *
 * <p>Two indexed lookups — {@code alarms.log_sheet_id} and {@code alarm_events.log_sheet_id} —
 * then the matching alarm rows by id and the round's own events. The page never scans the alarm tables.
 */
@Service
@RequiredArgsConstructor
public class LogSheetRelatedAlarms {

    /** Newest ids only. A round that raised more than this still opens each alarm from the queue. */
    public static final int LIMIT = 50;

    private final AlarmRepository alarms;
    private final AlarmEventRepository events;
    private final AlarmEvaluationRequestRepository requests;

    /**
     * The related alarms, and whether the readings still wait to be judged (roadmap §78).
     *
     * <p>The evaluation deletes its request in the transaction that writes the alarm, so once
     * {@code pending} is false the rows are complete. That holds only because the request is looked
     * for <b>before</b> the rows are read: the other way round, an evaluation that ended between the
     * two would give yesterday's rows marked as finished.
     */
    public record Answer(List<RelatedAlarm> rows, boolean pending) {
    }

    public Answer answerForSheet(long sheetId) {
        boolean pending = requests.existsByLogSheetId(sheetId);
        return new Answer(forSheet(sheetId), pending);
    }

    public Answer answerForFormSubmission(long submissionId) {
        boolean pending = requests.existsByFormSubmissionId(submissionId);
        return new Answer(forFormSubmission(submissionId), pending);
    }

    /** Breaches first, then the alarms this round only brought back to normal; newest first in each. */
    @Transactional(readOnly = true)
    public List<RelatedAlarm> forSheet(long sheetId) {
        List<Long> ids = alarms.findIdsRelatedToLogSheet(sheetId, LIMIT);
        return ids.isEmpty() ? List.of() : linked(ids,
                events.findByLogSheetIdAndAlarmIdInOrderByIdAsc(sheetId, ids),
                alarm -> Objects.equals(alarm.getLogSheetId(), sheetId));
    }

    /**
     * The same for a form filing's page (2026-12-12): the alarms whose newest evidence is this
     * filing, or whose history names it (V66).
     */
    @Transactional(readOnly = true)
    public List<RelatedAlarm> forFormSubmission(long submissionId) {
        List<Long> ids = alarms.findIdsRelatedToFormSubmission(submissionId, LIMIT);
        return ids.isEmpty() ? List.of() : linked(ids,
                events.findByFormSubmissionIdAndAlarmIdInOrderByIdAsc(submissionId, ids),
                alarm -> Objects.equals(alarm.getFormSubmissionId(), submissionId));
    }

    private List<RelatedAlarm> linked(List<Long> ids, List<AlarmEvent> named, Predicate<Alarm> newestIsHere) {
        Map<Long, Alarm> byId = alarms.findAllById(ids).stream()
                .collect(Collectors.toMap(Alarm::getId, Function.identity()));
        Map<Long, List<AlarmEvent>> eventsOf = named.stream().collect(Collectors.groupingBy(AlarmEvent::getAlarmId));
        return ids.stream().map(byId::get).filter(Objects::nonNull)
                .map(alarm -> RelatedAlarm.of(alarm, eventsOf.getOrDefault(alarm.getId(), List.of()), newestIsHere.test(alarm)))
                .sorted(Comparator.comparing(RelatedAlarm::isBackToNormal))
                .toList();
    }
}
