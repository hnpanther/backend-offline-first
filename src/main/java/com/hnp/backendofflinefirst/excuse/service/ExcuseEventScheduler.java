package com.hnp.backendofflinefirst.excuse.service;

import com.hnp.backendofflinefirst.excuse.repository.LogSheetExcuseEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Rounds go on expiring while a storm lasts and after it: each pass excuses those an event covers. One
 * transaction per event, and {@code SKIP LOCKED} inside it, so a round somebody is working on is left
 * for the next pass.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExcuseEventScheduler {

    /** How long after its end an event still picks up rounds that expired late, e.g. after an outage. */
    private static final Duration LOOK_BACK = Duration.ofDays(31);

    private final LogSheetExcuseEventRepository events;
    private final ExcuseEvents service;

    @Scheduled(fixedDelayString = "${app.scheduler.excuse-events-ms:60000}")
    public void excuseExpiredRounds() {
        long now = System.currentTimeMillis();
        for (Long eventId : events.findIdsToApply(now, now - LOOK_BACK.toMillis())) {
            try {
                int excused = service.apply(eventId, now);
                if (excused > 0) {
                    log.info("Excuse event {} covered {} expired log sheet(s)", eventId, excused);
                }
            } catch (RuntimeException e) {
                log.warn("Excuse event {} could not be applied; it is tried again on the next pass: {}", eventId, e.toString(), e);
            }
        }
    }
}
