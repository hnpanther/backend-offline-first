package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.DeviceStatus;
import com.hnp.backendofflinefirst.domain.SilentTabletView;
import com.hnp.backendofflinefirst.domain.TabletIdentity;
import com.hnp.backendofflinefirst.entity.ApiSession;
import com.hnp.backendofflinefirst.entity.TabletWatchExclusion;
import com.hnp.backendofflinefirst.repository.ApiSessionRepository;
import com.hnp.backendofflinefirst.repository.DeviceRepository;
import com.hnp.backendofflinefirst.repository.SilentTabletQuery;
import com.hnp.backendofflinefirst.repository.TabletWatchExclusionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Tablets that stopped contacting the server while work is waiting on them (V80), and the mark that
 * says a tablet is not operational and must not be warned about.
 *
 * <p>Plant-wide and not narrowed to a unit: the permission is ADMIN's alone. Nothing is stored about
 * silence itself, so a tablet leaves the list the moment it is in touch again.
 */
@Service
@RequiredArgsConstructor
public class SilentTabletService {

    static final int MAX_NOTE = 255;
    private static final long HOUR_MS = 60 * 60 * 1000L;

    private final SilentTabletQuery query;
    private final TabletWatchExclusionRepository exclusions;
    private final DeviceRepository devices;
    private final ApiSessionRepository sessions;
    private final AppSettingsService appSettings;

    @Transactional(readOnly = true)
    public Page<SilentTabletQuery.Row> list(SilentTabletView view, String q, long now, Pageable pageable) {
        long before = before(now);
        List<SilentTabletQuery.Row> rows = query.list(view, q, before, pageable.getOffset(), pageable.getPageSize());
        return new PageImpl<>(rows, pageable, query.count(view, q, before));
    }

    /** The dashboard's figure: the length of the list its tile opens. */
    @Transactional(readOnly = true)
    public long countSilent(long now) {
        return query.count(SilentTabletView.SILENT, null, before(now));
    }

    private long before(long now) {
        return now - appSettings.getSilentTabletHours() * HOUR_MS;
    }

    /**
     * Marks a tablet as not operational, or as operational again. Asking for the state it is already
     * in changes nothing, so a second press is harmless.
     */
    @Transactional
    public void setOperational(TabletIdentity identity, long id, boolean operational, String note,
                               long actorId, long now) {
        requireCurrent(identity, id);
        Optional<TabletWatchExclusion> open = identity == TabletIdentity.DEVICE
                ? exclusions.findByDeviceIdAndEndedAtIsNull(id) : exclusions.findBySessionIdAndEndedAtIsNull(id);
        if (operational) {
            open.ifPresent(mark -> {
                mark.setEndedAt(Math.max(now, mark.getExcludedAt()));
                mark.setEndedByUserId(actorId);
                exclusions.save(mark);
            });
            return;
        }
        if (open.isPresent()) {
            return;
        }
        String text = note == null ? "" : note.trim();
        if (text.length() > MAX_NOTE) {
            throw new IllegalArgumentException("The tablet note is too long.");
        }
        TabletWatchExclusion mark = new TabletWatchExclusion();
        if (identity == TabletIdentity.DEVICE) {
            mark.setDeviceId(id);
        } else {
            mark.setSessionId(id);
        }
        mark.setNote(text.isEmpty() ? null : text);
        mark.setExcludedAt(now);
        mark.setExcludedByUserId(actorId);
        exclusions.save(mark);
    }

    /**
     * The row the page showed must still be that tablet: an approved device, or the newest session of
     * its user. The device row is locked and the user's sign-ins are held back, so two presses, or a
     * press and a sign-in, take turns.
     */
    private void requireCurrent(TabletIdentity identity, long id) {
        if (identity == TabletIdentity.DEVICE) {
            devices.findByIdForUpdate(id).filter(d -> d.getStatus() == DeviceStatus.APPROVED)
                    .orElseThrow(() -> new IllegalArgumentException("This tablet is no longer in the list."));
            return;
        }
        ApiSession session = sessions.findById(id).filter(s -> s.getDeviceId() == null)
                .orElseThrow(() -> new IllegalArgumentException("This tablet is no longer in the list."));
        sessions.lockUserForSessionChange(ApiSessionService.SESSION_LOCK_NAMESPACE, session.getUserId().intValue());
        if (sessions.existsByUserIdAndIdGreaterThan(session.getUserId(), id)) {
            throw new IllegalArgumentException("This tablet is no longer in the list.");
        }
    }
}
