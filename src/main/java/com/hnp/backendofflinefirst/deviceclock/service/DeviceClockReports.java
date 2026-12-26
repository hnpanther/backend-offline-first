package com.hnp.backendofflinefirst.deviceclock.service;

import com.hnp.backendofflinefirst.deviceclock.domain.ClockEvidence;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReport;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReportFilter;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockSubject;
import com.hnp.backendofflinefirst.deviceclock.repository.ClockReportStore;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Work recorded while a tablet's clock was wrong (V81): written with the work itself, listed for an
 * administrator. A report never changes a stored time and never decides whether the work is accepted.
 */
@Service
@RequiredArgsConstructor
public class DeviceClockReports {

    private final ClockReportStore store;

    /** A completion the round now stands on, or one kept for review beside it. */
    @Transactional
    public void ofRound(long logSheetId, boolean keptForReview, ClockEvidence evidence, Long userId, long now) {
        if (evidence.issue() != null) {
            store.insert(ClockSubject.ROUND, logSheetId, keptForReview, evidence, userId, now);
        }
    }

    /** A form's final submit. */
    @Transactional
    public void ofForm(long formSubmissionId, ClockEvidence evidence, Long userId, long now) {
        if (evidence.issue() != null) {
            store.insert(ClockSubject.FORM, formSubmissionId, false, evidence, userId, now);
        }
    }

    /** Whether a round's completion time is only the tablet's last contact with the server. */
    @Transactional(readOnly = true)
    public boolean isCompletionUncertain(Long logSheetId, Long completedAt) {
        return logSheetId != null && completedAt != null && store.isUncertain(logSheetId, completedAt);
    }

    @Transactional(readOnly = true)
    public Page<ClockReport> list(ClockReportFilter filter, Pageable pageable) {
        return new PageImpl<>(store.list(filter, pageable.getOffset(), pageable.getPageSize()), pageable,
                store.count(filter));
    }
}
