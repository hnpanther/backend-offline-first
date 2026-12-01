package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FormDraftDiscardServiceTest {

    @Mock
    private FormSubmissionRepository repository;
    @Mock
    private FormAccessService access;
    @InjectMocks
    private FormSubmissionService service;

    @Test
    void aLostSaveIsDiscardedByTheTabletsLocalId() {
        FormSubmission draft = new FormSubmission();
        draft.setId(44L);
        draft.setLocalId("local-1");
        draft.setStatus(FormSubmissionStatus.DRAFT);
        draft.setReportedByUserId(7L);
        when(repository.findByReportedByUserIdAndLocalId(7L, "local-1")).thenReturn(Optional.of(draft));
        when(access.requireVisibleForUpdate(7L, 44L)).thenReturn(draft);

        var result = service.discardDraft(7L, null, "local-1");

        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        assertThat(result.getSubmissionId()).isEqualTo(44L);
        verify(repository).delete(draft);
    }

    @Test
    void aLocalIdThatWasNeverStoredIsNotFound() {
        when(repository.findByReportedByUserIdAndLocalId(7L, "missing")).thenReturn(Optional.empty());

        var result = service.discardDraft(7L, null, "missing");

        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_NOT_FOUND);
    }
}
