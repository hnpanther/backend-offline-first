package com.hnp.backendofflinefirst.excuse.service;

import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseReason;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.Evidence;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.EventRow;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.Filter;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.GroupBy;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.GroupRow;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.Row;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.LogSheetSupervisorGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** What the pages show about excuses, always within the reader's own units. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ExcuseReader {

    static final String DECIDE = "POST:/log-sheet-excuses";
    static final String COMPLETE = "POST:/log-sheets/{id}/complete";
    /** Rounds of other units due this close to the round's own deadline are «the same hours». */
    private static final long SAME_HOURS = Duration.ofHours(12).toMillis();

    private final ExcuseQueries queries;
    private final AssetAccessService access;
    private final LogSheetSupervisorGuard supervisorGuard;

    /**
     * The excuse part of a round's page.
     *
     * @param current   the excuse that counts now, or null
     * @param past      the ones taken back or overtaken, newest first
     * @param evidence  filled only while a decision waits and the reader may take it
     * @param mayDecide the reader supervises the unit and holds the permission
     * @param mayRecord the reader may excuse this round themself
     * @param mayAsk    the reader holds the round and may say they could not do it
     */
    public record RoundView(Row current, List<Row> past, Evidence evidence, boolean mayDecide,
                            boolean mayRecord, boolean mayAsk, List<ExcuseReason> reasons) {

        /** Whether there is a reason to read; the buttons that record one stand with the round's other actions. */
        public boolean shown() {
            return current != null || !past.isEmpty();
        }
    }

    public RoundView ofRound(LogSheet sheet) {
        List<Row> all = queries.ofRound(sheet.getId());
        Row current = all.stream().filter(row -> row.state() != ExcuseState.WITHDRAWN).findFirst().orElse(null);
        List<Row> past = all.stream().filter(row -> row.state() == ExcuseState.WITHDRAWN).toList();
        Long userId = SecurityUtils.currentUserId();
        boolean mayDecide = SecurityUtils.hasPermission(DECIDE) && supervisorGuard.supervises(userId, sheet);
        LogSheetStatus status = sheet.getStatus();
        boolean undone = status == LogSheetStatus.ASSIGNED || status == LogSheetStatus.IN_PROGRESS
                || status == LogSheetStatus.EXPIRED;
        boolean finished = status != null && status.isCompleted();
        boolean mayRecord = mayDecide && current == null && (undone || finished);
        boolean mayAsk = !mayDecide && undone && userId != null && Objects.equals(userId, sheet.getAssigneeUserId())
                && SecurityUtils.hasPermission(COMPLETE) && (current == null || current.state() == ExcuseState.REQUESTED);
        Evidence evidence = mayDecide && current != null && current.state() == ExcuseState.REQUESTED
                ? queries.evidence(sheet.getId(), SAME_HOURS) : null;
        return new RoundView(current, past, evidence, mayDecide, mayRecord, mayAsk, ExcuseReason.all());
    }

    public Page<Row> list(Filter filter, Pageable pageable) {
        return inScope(pageable, units -> queries.count(filter, units),
                units -> queries.list(filter, units, pageable.getOffset(), pageable.getPageSize()));
    }

    public long waiting() {
        Set<Long> units = access.visibleUnitIds();
        return units != null && units.isEmpty() ? 0
                : queries.count(new Filter(ExcuseState.REQUESTED, null, null, null, null), units);
    }

    public Page<EventRow> events(Pageable pageable) {
        return inScope(pageable, queries::countEvents,
                units -> queries.events(units, pageable.getOffset(), pageable.getPageSize()));
    }

    public List<GroupRow> grouped(GroupBy by, long from) {
        Set<Long> units = access.visibleUnitIds();
        return units != null && units.isEmpty() ? List.of() : queries.grouped(by, units, from);
    }

    public long skippedRuns(long from) {
        Set<Long> units = access.visibleUnitIds();
        return units != null && units.isEmpty() ? 0 : queries.skippedRuns(units, from);
    }

    private <T> Page<T> inScope(Pageable pageable, Function<Set<Long>, Long> count, Function<Set<Long>, List<T>> rows) {
        Set<Long> units = access.visibleUnitIds();
        if (units != null && units.isEmpty()) {
            return Page.empty(pageable);
        }
        return new PageImpl<>(rows.apply(units), pageable, count.apply(units));
    }
}
