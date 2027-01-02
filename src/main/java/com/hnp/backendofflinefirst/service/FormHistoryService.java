package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.HistoryResyncException;
import com.hnp.backendofflinefirst.dto.FilingNeedDto;
import com.hnp.backendofflinefirst.dto.FormHistoryPage;
import com.hnp.backendofflinefirst.dto.FormSubmissionDto;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

/** The feed of one author's filings, by position. It is what carries a filing between two tablets. */
@Service
@RequiredArgsConstructor
public class FormHistoryService {

    /** The most ids one {@link #held} request may ask about. */
    static final int MAX_HELD_IDS = 100;

    private final FormSubmissionRepository submissionRepository;
    private final AssetMaintenanceNeedRepository needRepository;

    /**
     * @param generation what the tablet saved with its position, empty when it saved none, and null from
     *                   a build that does not know it. Such a build keeps the old refusal.
     */
    @Transactional(readOnly = true)
    public FormHistoryPage historyPage(Long userId, long after, Long through, long since, int size, String generation) {
        if (after < 0 || since < 0 || size < 1 || size > 100 || (through != null && through < after)) {
            throw invalidCursor();
        }
        String current = submissionRepository.historyGeneration();
        long head = submissionRepository.historyHead(userId);
        if (generation != null && after > 0 && (after > head || !generation.equals(current))) {
            throw new HistoryResyncException();
        }
        long end = through == null ? head : Math.min(head, through);
        if (end < after) throw invalidCursor();

        var limit = PageRequest.of(0, size + 1);
        var rows = submissionRepository.historyPage(userId, after, end, since, limit);
        var removals = submissionRepository.historyRemovals(userId, after, end, limit);
        long[] positions = LongStream.concat(
                rows.stream().mapToLong(row -> row.getHistoryPosition()),
                removals.stream().mapToLong(FormSubmissionRepository.Removal::getPosition)).sorted().toArray();
        boolean hasMore = positions.length > size;
        long next = hasMore ? positions[size - 1] : end;
        var needs = needRepository.findByFormSubmissionIdIn(rows.stream().map(FormSubmission::getId).toList()).stream()
                .collect(Collectors.groupingBy(AssetMaintenanceNeed::getFormSubmissionId));
        return new FormHistoryPage(userId, next, end, hasMore,
                rows.stream().filter(row -> row.getHistoryPosition() <= next).map(row -> withNeeds(row, needs)).toList(),
                removals.stream().filter(removal -> removal.getPosition() <= next)
                        .map(removal -> new FormHistoryPage.Filing(removal.getId(), removal.getLocalId())).toList(),
                current);
    }

    /** One filing as a tablet reads it; only its author is told what became of it. */
    @Transactional(readOnly = true)
    public FormSubmissionDto copyFor(Long userId, FormSubmission filing) {
        return Objects.equals(userId, filing.getReportedByUserId())
                ? withNeeds(filing, Map.of(filing.getId(), needRepository.findByFormSubmissionIdIn(List.of(filing.getId()))))
                : FormSubmissionDto.from(filing);
    }

    private static FormSubmissionDto withNeeds(FormSubmission filing, Map<Long, List<AssetMaintenanceNeed>> needs) {
        FormSubmissionDto copy = FormSubmissionDto.from(filing);
        copy.setNeeds(needs.getOrDefault(filing.getId(), List.of()).stream().map(FilingNeedDto::from).toList());
        return copy;
    }

    /** Which of these filings the author still has here. Asked after a restore, about copies the feed did not name. */
    @Transactional(readOnly = true)
    public List<FormHistoryPage.Filing> held(Long userId, List<Long> ids) {
        if (ids.size() > MAX_HELD_IDS) {
            throw new IllegalArgumentException("تعداد شناسه‌ها در یک درخواست بیش از حد مجاز است.");
        }
        return ids.isEmpty() ? List.of() : submissionRepository.findByReportedByUserIdAndIdIn(userId, ids).stream()
                .map(row -> new FormHistoryPage.Filing(row.getId(), row.getLocalId())).toList();
    }

    private static IllegalArgumentException invalidCursor() {
        return new IllegalArgumentException("Invalid history cursor or page size.");
    }
}
