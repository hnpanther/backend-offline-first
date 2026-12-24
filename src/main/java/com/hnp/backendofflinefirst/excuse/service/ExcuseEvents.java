package com.hnp.backendofflinefirst.excuse.service;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseText;
import com.hnp.backendofflinefirst.excuse.entity.LogSheetExcuseEvent;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseRounds;
import com.hnp.backendofflinefirst.excuse.repository.LogSheetExcuseEventRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.LogSheetSupervisorGuard;
import com.hnp.backendofflinefirst.service.OperationalUnitScopeService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Events that stopped the work of whole units (V79). An event's reach is one rule — an expired round
 * of its units whose deadline falls inside it — and {@link #apply} brings the rounds in line with it,
 * after it is recorded, changed or cancelled and again as further rounds expire.
 */
@Service
@RequiredArgsConstructor
public class ExcuseEvents {

    /** A typing mistake in a year must not excuse, or hold back, a plant for ever. */
    static final Duration LONGEST = Duration.ofDays(92);
    private static final Duration OLDEST_START = Duration.ofDays(366);
    private static final Duration FURTHEST_START = Duration.ofDays(31);
    static final int MAX_TITLE = 150;
    private static final int BATCH = 500;

    private final LogSheetExcuseEventRepository events;
    private final ExcuseRounds rounds;
    private final OperationalUnitRepository units;
    private final OperationalUnitScopeService unitScope;
    private final LogSheetSupervisorGuard supervisorGuard;

    public record NewEvent(String title, String reasonCode, String comment, Long fromAt, Long toAt,
                           boolean suspendGeneration, Set<Long> unitIds) {
    }

    /** @return how many rounds it excused at once */
    @Transactional
    public int record(NewEvent form, Long actorUserId) {
        ExcuseText text = ExcuseText.typed(form.reasonCode(), form.comment());
        String title = ExcuseText.clean(form.title());
        if (title == null || title.length() > MAX_TITLE) {
            throw new IllegalArgumentException("Give the event a title of at most 150 characters.");
        }
        if (form.unitIds() == null || form.unitIds().isEmpty()) {
            throw new IllegalArgumentException("Choose at least one unit for the event.");
        }
        long now = System.currentTimeMillis();
        checkRange(form.fromAt(), form.toAt(), now);
        if (units.findAllById(form.unitIds()).size() != form.unitIds().size()) {
            throw new IllegalArgumentException("Operational unit not found.");
        }
        requireSupervises(form.unitIds(), actorUserId);

        LogSheetExcuseEvent event = new LogSheetExcuseEvent();
        event.setTitle(title);
        event.setReason(text.reason());
        event.setComment(text.comment());
        event.setFromAt(form.fromAt());
        event.setToAt(form.toAt());
        event.setSuspendGeneration(form.suspendGeneration());
        event.setUnitIds(unitScope.withSubUnits(form.unitIds()));
        event.setCreatedByUserId(actorUserId);
        event.setCreatedAt(now);
        event.setUpdatedAt(now);
        events.saveAndFlush(event);
        return bringInLine(event, actorUserId, now);
    }

    /** The storm ended sooner or later than was said: rounds outside the new range lose the excuse. */
    @Transactional
    public int changeEnd(Long eventId, Long toAt, Long actorUserId) {
        LogSheetExcuseEvent event = lockLive(eventId, actorUserId);
        checkRange(event.getFromAt(), toAt, System.currentTimeMillis());
        long now = System.currentTimeMillis();
        event.setToAt(toAt);
        event.setUpdatedAt(now);
        events.saveAndFlush(event);
        return bringInLine(event, actorUserId, now);
    }

    /** Recorded by mistake: every excuse it gave is taken back. Rounds it held back are not raised later. */
    @Transactional
    public void cancel(Long eventId, String comment, Long actorUserId) {
        String reason = ExcuseText.clean(comment);
        if (reason == null) {
            throw new IllegalArgumentException("Write why the event is cancelled.");
        }
        LogSheetExcuseEvent event = lockLive(eventId, actorUserId);
        long now = System.currentTimeMillis();
        event.setCancelledAt(now);
        event.setCancelledByUserId(actorUserId);
        event.setCancelComment(reason);
        event.setUpdatedAt(now);
        events.saveAndFlush(event);
        bringInLine(event, actorUserId, now);
    }

    /** For the scheduler: rounds that expired since the event was recorded. */
    @Transactional
    public int apply(Long eventId, long now) {
        return events.lockById(eventId).filter(event -> !event.isCancelled())
                .map(event -> bringInLine(event, event.getCreatedByUserId(), now)).orElse(0);
    }

    /**
     * Whether a scheduled round of this unit is held back at this moment; the occurrence is recorded,
     * so the missing round can be counted. Joins the generation's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdsBack(Long templateId, Long unitId, long occurrence, long now) {
        Optional<Long> event = unitId == null ? Optional.empty()
                : events.findSuspending(unitId, occurrence).stream().findFirst();
        event.ifPresent(id -> rounds.skipped(id, templateId, occurrence, now));
        return event.isPresent();
    }

    private int bringInLine(LogSheetExcuseEvent event, Long actorUserId, long now) {
        List<Long> over = rounds.lockNoLongerCovered(event);
        if (!over.isEmpty()) {
            rounds.withdrawFrom(event, over, actorUserId, ExcuseText.clean("عذر رویداد «" + event.getTitle() + "» برداشته شد"), now);
        }
        if (event.isCancelled()) {
            return 0;
        }
        String line = ExcuseText.clean("رویداد «" + event.getTitle() + "»: "
                + new ExcuseText(event.getReason(), event.getComment()).line());
        int excused = 0;
        List<Long> batch;
        while (!(batch = rounds.lockUncovered(event, BATCH)).isEmpty()) {
            rounds.excuseBy(event, batch, line, now);
            excused += batch.size();
        }
        return excused;
    }

    private LogSheetExcuseEvent lockLive(Long eventId, Long actorUserId) {
        LogSheetExcuseEvent event = events.lockById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Event not found."));
        requireSupervises(event.getUnitIds(), actorUserId);
        if (event.isCancelled()) {
            throw new IllegalStateException("This event was cancelled.");
        }
        return event;
    }

    private void requireSupervises(Set<Long> unitIds, Long actorUserId) {
        if (!unitIds.stream().allMatch(unit -> supervisorGuard.supervises(actorUserId, unit))) {
            throw new AccessDeniedException("You are not the supervisor of this unit.");
        }
    }

    private static void checkRange(Long from, Long to, long now) {
        if (from == null || to == null || to <= from) {
            throw new IllegalArgumentException("The end of the event must be after its start.");
        }
        if (to - from > LONGEST.toMillis()) {
            throw new IllegalArgumentException("An event may last at most 92 days.");
        }
        if (from < now - OLDEST_START.toMillis() || from > now + FURTHEST_START.toMillis()) {
            throw new IllegalArgumentException("The event must start within the last year or the next 31 days.");
        }
    }
}
