package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import com.hnp.backendofflinefirst.repository.LogSheetReadingDecisionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which assets of a round hold no reading <b>because a supervisor rejected it</b> (V87).
 *
 * <p>Read, never stored: the row is empty and the asset's newest decision is a rejection. A reading that
 * arrives later therefore ends it by itself, and no write path has a flag to clear. A round where every
 * asset was read costs no query.
 */
@Service
@RequiredArgsConstructor
public class RejectedReadings {

    private final LogSheetReadingDecisionRepository decisionRepository;

    /** The rejection that stands on each such asset, by entry id. */
    @Transactional(readOnly = true)
    public Map<Long, LogSheetReadingDecision> of(Long logSheetId, Collection<LogSheetEntry> entries) {
        if (entries.stream().allMatch(entry -> FormDataValidationSupport.hasMeaningfulFormData(entry.getFormData()))) {
            return Map.of();
        }
        return standing(decisionRepository.findByLogSheetIdOrderByIdDesc(logSheetId), entries);
    }

    /** As {@link #of(Long, Collection)}, for a caller that already read the round's decisions, newest first. */
    public Map<Long, LogSheetReadingDecision> standing(List<LogSheetReadingDecision> newestFirst,
                                                       Collection<LogSheetEntry> entries) {
        Set<Long> empty = new HashSet<>();
        for (LogSheetEntry entry : entries) {
            if (!FormDataValidationSupport.hasMeaningfulFormData(entry.getFormData())) {
                empty.add(entry.getId());
            }
        }
        Map<Long, LogSheetReadingDecision> latest = new HashMap<>();
        newestFirst.forEach(decision -> latest.putIfAbsent(decision.getLogSheetEntryId(), decision));
        latest.values().removeIf(decision -> decision.getKind() != ReadingDecisionKind.REJECT
                || !empty.contains(decision.getLogSheetEntryId()));
        return latest;
    }
}
