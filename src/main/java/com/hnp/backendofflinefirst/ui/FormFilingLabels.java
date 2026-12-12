package com.hnp.backendofflinefirst.ui;

import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The title of the form behind a filing, for the alarm and maintenance-need pages (2026-12-12):
 * «بازرسی روانکاری #1102» reads as a source, «#1102» does not.
 *
 * <p>Two primary-key lookups for a whole page, never one per row. A filing or form that no longer
 * exists has no entry; the page then shows the bare id, as it did before.
 */
@Component
@RequiredArgsConstructor
public class FormFilingLabels {

    private final FormSubmissionRepository submissionRepository;
    private final FormDefinitionRepository definitionRepository;

    /** Filing id → its form's title. */
    @Transactional(readOnly = true)
    public Map<Long, String> titlesBySubmission(Collection<Long> submissionIds) {
        Set<Long> ids = submissionIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> definitionBySubmission = new HashMap<>();
        for (FormSubmission submission : submissionRepository.findAllById(ids)) {
            definitionBySubmission.put(submission.getId(), submission.getFormDefinitionId());
        }
        Map<Long, String> titles = titlesByDefinition(definitionBySubmission.values());
        Map<Long, String> out = new HashMap<>();
        definitionBySubmission.forEach((submissionId, definitionId) -> {
            String title = titles.get(definitionId);
            if (title != null) {
                out.put(submissionId, title);
            }
        });
        return out;
    }

    /** Form definition id → its title. */
    @Transactional(readOnly = true)
    public Map<Long, String> titlesByDefinition(Collection<Long> definitionIds) {
        Set<Long> ids = definitionIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        return definitionRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(FormDefinition::getId, FormDefinition::getTitle, (a, b) -> a));
    }
}
