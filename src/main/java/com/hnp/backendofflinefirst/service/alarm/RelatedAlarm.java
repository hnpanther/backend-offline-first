package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.domain.AlarmEventType;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AlarmEvent;

import java.util.List;

/**
 * An alarm on the page of one round or filing, with what that record did to it.
 *
 * <p>The alarm's own value belongs to its newest breaching reading, which may be another round's. The
 * round that brought it back to normal is listed too, so a page showing only the alarm said «۷۱» and
 * «تعیین تکلیف نشده» about a round that had recorded a normal ۷۰.
 *
 * @param role        why the alarm is listed here; null when its newest breaching reading is here and
 *                    no event names it
 * @param value       what this record contributed, as its event kept it
 * @param breachCause why that value breached; null for a normal one
 */
public record RelatedAlarm(Alarm alarm, AlarmEventType role, String value, String breachCause) {

    /** What a record's page says first when several events name it, the most telling one first. */
    private static final List<AlarmEventType> BREACHES = List.of(AlarmEventType.RAISED, AlarmEventType.ESCALATED,
            AlarmEventType.REACTIVATED, AlarmEventType.OCCURRED);

    /**
     * @param events       this alarm's events that name the record, oldest first
     * @param newestIsHere whether the alarm's newest breaching reading is this record's
     */
    static RelatedAlarm of(Alarm alarm, List<AlarmEvent> events, boolean newestIsHere) {
        AlarmEvent last = events.isEmpty() ? null : events.get(events.size() - 1);
        // A record corrected from a breach to a normal value has both kinds; the later one stands,
        // unless the alarm itself still points here.
        if (!newestIsHere && last != null && last.getEventType() == AlarmEventType.RETURNED_TO_NORMAL) {
            return new RelatedAlarm(alarm, AlarmEventType.RETURNED_TO_NORMAL, last.getValueText(), null);
        }
        AlarmEventType role = BREACHES.stream()
                .filter(type -> events.stream().anyMatch(event -> event.getEventType() == type))
                .findFirst().orElse(null);
        if (newestIsHere) {
            return new RelatedAlarm(alarm, role, alarm.getLastValue(), alarm.getLastBreachCause());
        }
        AlarmEvent breach = events.stream().filter(event -> BREACHES.contains(event.getEventType()))
                .reduce((earlier, later) -> later).orElse(null);
        return new RelatedAlarm(alarm, role, breach == null ? null : breach.getValueText(),
                breach == null ? null : breach.getBreachCause());
    }

    /** This record's reading was normal and ended the breach. */
    public boolean isBackToNormal() {
        return role == AlarmEventType.RETURNED_TO_NORMAL;
    }

    public String roleFa() {
        return role == null ? "آخرین تخطی" : role.labelFa();
    }

    /** The condition is over and nobody has said they saw it: the alarm waits for «دیدم», not for a repair. */
    public boolean isNormalUnseen() {
        return alarm.getState() == AlarmState.OPEN && alarm.getReturnedToNormalAt() != null;
    }
}
