package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.dto.FormHistoryPage;
import com.hnp.backendofflinefirst.dto.FormSubmissionDto;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FormHistoryService {
    private final FormSubmissionRepository submissionRepository;

    @Transactional(readOnly = true)
    public FormHistoryPage historyPage(Long userId, long after, Long through, long since, int size) {
        if (after < 0 || since < 0 || size < 1 || size > 100 || (through != null && through < after)) {
            throw new IllegalArgumentException("Invalid history cursor or page size.");
        }
        long head = submissionRepository.historyHead(userId);
        long end = through == null ? head : Math.min(head, through);
        if (end < after) throw new IllegalArgumentException("Invalid history cursor or page size.");
        var rows = submissionRepository.historyPage(userId, after, end, since, PageRequest.of(0, size + 1));
        boolean hasMore = rows.size() > size;
        var page = hasMore ? rows.subList(0, size) : rows;
        long next = hasMore ? page.getLast().getHistoryPosition() : end;
        return new FormHistoryPage(userId, next, end, hasMore, page.stream().map(FormSubmissionDto::from).toList());
    }
}
