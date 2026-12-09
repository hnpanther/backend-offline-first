package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.entity.Alarm;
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
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogSheetRelatedAlarmsTest {

    @Mock AlarmRepository alarms;
    @InjectMocks LogSheetRelatedAlarms related;

    @Test
    void loadsOnlyTheIdsTheIndexQueryReturnedAndKeepsThatOrder() {
        when(alarms.findIdsRelatedToLogSheet(7L, LogSheetRelatedAlarms.LIMIT)).thenReturn(List.of(9L, 3L));
        when(alarms.findAllById(List.of(9L, 3L))).thenReturn(List.of(alarm(3L), alarm(9L)));

        assertThat(related.forSheet(7L)).extracting(Alarm::getId).containsExactly(9L, 3L);
        verify(alarms, never()).findAll();
    }

    @Test
    void anEmptyRoundDoesNotLoadAlarmRows() {
        when(alarms.findIdsRelatedToLogSheet(4L, LogSheetRelatedAlarms.LIMIT)).thenReturn(List.of());

        assertThat(related.forSheet(4L)).isEmpty();
        verify(alarms, never()).findAllById(org.mockito.ArgumentMatchers.any());
    }

    private static Alarm alarm(long id) {
        Alarm alarm = new Alarm();
        alarm.setId(id);
        return alarm;
    }
}
