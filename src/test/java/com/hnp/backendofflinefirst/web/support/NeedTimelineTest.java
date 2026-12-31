package com.hnp.backendofflinefirst.web.support;

import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeedEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NeedTimelineTest {

    private static final String REQUEST = "صدور درخواست کار → CMMS (درخواست f6ce7f0a)";
    private long clock = 1000;

    @Test
    void theStepsOfOneRequestStandUnderIt() {
        List<NeedTimeline.Entry> timeline = NeedTimeline.of(List.of(
                event(MaintenanceNeedEventType.RAISED, null, MaintenanceNeedState.OPEN, "از آلارم #34", 7L),
                event(MaintenanceNeedEventType.ACTION_REQUESTED, REQUEST + " — سرپرست اصلی تعیین نشده", 7L),
                event(MaintenanceNeedEventType.STARTED, MaintenanceNeedState.OPEN, MaintenanceNeedState.IN_PROGRESS, "شروع", 7L),
                event(MaintenanceNeedEventType.ACTION_REQUESTED, REQUEST.replace("f6ce7f0a", "03bb3473"), 7L),
                event(MaintenanceNeedEventType.ACTION_FAILED, REQUEST.replace("f6ce7f0a", "03bb3473") + " — ConnectException", null),
                event(MaintenanceNeedEventType.ACTION_COMPLETED, REQUEST + " — گزارش «cmms2» — شماره: WO-7 — Done — by test", null)
        ), "از آلارم #34", Map.of(7L, "مدیر"));

        assertThat(timeline).extracting(NeedTimeline.Entry::event).containsExactly("REQUEST", "REQUEST", "STARTED", "RAISED");
        assertThat(timeline.get(3).actor()).isEqualTo("مدیر");
        assertThat(timeline.get(3).stateAfter()).isNull();
        assertThat(timeline.get(2)).extracting(NeedTimeline.Entry::stateBefore, NeedTimeline.Entry::stateAfter)
                .containsExactly("باز", "در حال انجام");

        // Asked first but answered last, so it stands on top, with its newest step as its state.
        NeedTimeline.Entry request = timeline.get(0);
        assertThat(request).extracting(NeedTimeline.Entry::title, NeedTimeline.Entry::target, NeedTimeline.Entry::requestId)
                .containsExactly("صدور درخواست کار", "CMMS", "f6ce7f0a");
        assertThat(request.steps()).hasSize(2);
        assertThat(request.steps().getLast().detail()).isEqualTo("سرپرست اصلی تعیین نشده");
        assertThat(request.last()).extracting(NeedTimeline.Step::reporter, NeedTimeline.Step::externalId, NeedTimeline.Step::detail,
                NeedTimeline.Step::actor).containsExactly("cmms2", "WO-7", "Done — by test", "سامانه");
        assertThat(timeline.get(1).last().detail()).contains("برقرار نشد").contains("ConnectException");
    }

    @Test
    void aNoteOfAnotherShapeIsShownAsItWasWritten() {
        assertThat(NeedTimeline.of(List.of(event(MaintenanceNeedEventType.ACTION_SENT, "متن قدیمی", null),
                event(MaintenanceNeedEventType.ACTION_SENT, null, null),
                event(MaintenanceNeedEventType.CANCELLED, MaintenanceNeedState.OPEN, MaintenanceNeedState.CANCELLED,
                        REQUEST, 9L)), null, Map.of()))
                .extracting(NeedTimeline.Entry::note).containsExactly(REQUEST, null, "متن قدیمی");
    }

    private AssetMaintenanceNeedEvent event(MaintenanceNeedEventType type, String note, Long actor) {
        return event(type, MaintenanceNeedState.OPEN, MaintenanceNeedState.OPEN, note, actor);
    }

    private AssetMaintenanceNeedEvent event(MaintenanceNeedEventType type, MaintenanceNeedState before, MaintenanceNeedState after,
                                            String note, Long actor) {
        AssetMaintenanceNeedEvent event = new AssetMaintenanceNeedEvent();
        event.setEventType(type);
        event.setStateBefore(before);
        event.setStateAfter(after);
        event.setNote(note);
        event.setActorUserId(actor);
        event.setOccurredAt(clock++);
        return event;
    }
}
