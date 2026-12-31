package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.domain.AlarmEventType;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AlarmEvent;
import com.hnp.backendofflinefirst.repository.AlarmEventRepository;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogSheetRelatedAlarmsTest {

    private static final long SHEET = 7L;

    @Mock AlarmRepository alarms;
    @Mock AlarmEventRepository events;
    @Mock com.hnp.backendofflinefirst.repository.AlarmEvaluationRequestRepository requests;
    @InjectMocks LogSheetRelatedAlarms related;

    @Test
    void loadsOnlyTheIdsTheIndexQueryReturnedAndKeepsThatOrder() {
        given(List.of(alarm(3L, SHEET, "8"), alarm(9L, SHEET, "9")), List.of(9L, 3L), List.of());

        assertThat(related.forSheet(SHEET)).extracting(r -> r.alarm().getId()).containsExactly(9L, 3L);
        verify(alarms, never()).findAll();
    }

    @Test
    void anEmptyRoundDoesNotLoadAlarmRows() {
        when(alarms.findIdsRelatedToLogSheet(4L, LogSheetRelatedAlarms.LIMIT)).thenReturn(List.of());

        assertThat(related.forSheet(4L)).isEmpty();
        verify(alarms, never()).findAllById(org.mockito.ArgumentMatchers.any());
        verifyNoInteractions(events);
    }

    /** The reported case: round 445 recorded a normal 70 and was shown with round 444's 71. */
    @Test
    void theRoundThatEndedABreachShowsItsOwnNormalValueAndComesAfterTheBreaches() {
        Alarm ended = alarm(43L, 6L, "71");
        ended.setReturnedToNormalAt(1L);
        given(List.of(ended, alarm(42L, SHEET, "8")), List.of(43L, 42L), List.of(
                event(43L, AlarmEventType.RETURNED_TO_NORMAL, "70"), event(42L, AlarmEventType.OCCURRED, "8")));

        List<RelatedAlarm> rows = related.forSheet(SHEET);

        assertThat(rows).extracting(r -> r.alarm().getId()).containsExactly(42L, 43L);
        assertThat(rows.get(0).roleFa()).isEqualTo("تکرار تخطی");
        assertThat(rows.get(0).isBackToNormal()).isFalse();
        assertThat(rows.get(1).roleFa()).isEqualTo("بازگشت به حالت عادی");
        assertThat(rows.get(1).value()).isEqualTo("70");
        assertThat(rows.get(1).isBackToNormal()).isTrue();
        assertThat(rows.get(1).isNormalUnseen()).isTrue();
    }

    @Test
    void anEarlierRoundKeepsTheValueItRecordedWhenALaterOneBreachedAgain() {
        given(List.of(alarm(5L, 8L, "95")), List.of(5L), List.of(event(5L, AlarmEventType.RAISED, "71")));

        assertThat(related.forSheet(SHEET)).singleElement().satisfies(row -> {
            assertThat(row.value()).isEqualTo("71");
            assertThat(row.role()).isEqualTo(AlarmEventType.RAISED);
        });
    }

    @Test
    void severalEventsOfOneRoundSayTheMostTellingOne() {
        given(List.of(alarm(5L, SHEET, "95")), List.of(5L), List.of(
                event(5L, AlarmEventType.OCCURRED, "95"), event(5L, AlarmEventType.REACTIVATED, "95")));

        assertThat(related.forSheet(SHEET).get(0).role()).isEqualTo(AlarmEventType.REACTIVATED);
    }

    /** Reopened and corrected: from a breach to normal, and from normal to a breach. */
    @Test
    void aCorrectedRoundSaysWhatItsLastValueDid() {
        given(List.of(alarm(5L, 6L, "80"), alarm(4L, SHEET, "90")), List.of(5L, 4L), List.of(
                event(5L, AlarmEventType.OCCURRED, "95"), event(5L, AlarmEventType.RETURNED_TO_NORMAL, "60"),
                event(4L, AlarmEventType.RETURNED_TO_NORMAL, "60")));

        List<RelatedAlarm> rows = related.forSheet(SHEET);
        assertThat(rows).extracting(r -> r.alarm().getId()).containsExactly(4L, 5L);
        assertThat(rows).extracting(RelatedAlarm::value).containsExactly("90", "60");
        assertThat(rows).extracting(RelatedAlarm::isBackToNormal).containsExactly(false, true);
        assertThat(rows.get(0).roleFa()).as("breaching here, but no event says so").isEqualTo("آخرین تخطی");
    }

    @Test
    void onlyAnOpenAlarmWaitsToBeSeen() {
        Alarm closed = alarm(5L, SHEET, "9");
        closed.setReturnedToNormalAt(1L);
        closed.setState(AlarmState.CLOSED);
        given(List.of(closed), List.of(5L), List.of());

        assertThat(related.forSheet(SHEET).get(0).isNormalUnseen()).isFalse();
    }

    private void given(List<Alarm> rows, List<Long> ids, List<AlarmEvent> named) {
        when(alarms.findIdsRelatedToLogSheet(SHEET, LogSheetRelatedAlarms.LIMIT)).thenReturn(ids);
        when(alarms.findAllById(ids)).thenReturn(rows);
        when(events.findByLogSheetIdAndAlarmIdInOrderByIdAsc(SHEET, ids)).thenReturn(named);
    }

    private static Alarm alarm(long id, long newestSheet, String lastValue) {
        Alarm alarm = new Alarm();
        alarm.setId(id);
        alarm.setLogSheetId(newestSheet);
        alarm.setLastValue(lastValue);
        alarm.setState(AlarmState.OPEN);
        return alarm;
    }

    private static AlarmEvent event(long alarmId, AlarmEventType type, String value) {
        AlarmEvent event = new AlarmEvent();
        event.setAlarmId(alarmId);
        event.setEventType(type);
        event.setValueText(value);
        return event;
    }
}
