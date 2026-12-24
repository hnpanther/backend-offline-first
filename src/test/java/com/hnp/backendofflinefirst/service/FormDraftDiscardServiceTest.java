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
    @Mock
    private FormSubmissionActionLogger history;
    @InjectMocks
    private FormSubmissionService service;

    @Test
    void aLostSaveIsDiscardedByTheTabletsLocalId() {
        FormSubmission draft = new FormSubmission();
        draft.setId(44L);
        draft.setDraftClientActionId("save");
        draft.setLocalId("local-1");
        draft.setStatus(FormSubmissionStatus.DRAFT);
        draft.setReportedByUserId(7L);
        when(repository.findByReportedByUserIdAndLocalId(7L, "local-1")).thenReturn(Optional.of(draft));
        when(access.requireVisibleForUpdate(7L, 44L)).thenReturn(draft);

        var result = service.discardDraft(7L, null, "local-1", null, "save", null);

        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        assertThat(result.getSubmissionId()).isEqualTo(44L);
        verify(repository).delete(draft);
    }

    @Test
    void reopenedAndStaleDraftsRemainAvailable() {
        FormSubmission draft = new FormSubmission();
        draft.setId(44L);
        draft.setUpdatedAt(21L);
        draft.setReportedByUserId(7L);
        draft.setStatus(FormSubmissionStatus.DRAFT);
        when(repository.findById(44L)).thenReturn(Optional.of(draft));
        when(access.requireVisibleForUpdate(7L, 44L)).thenReturn(draft);
        assertThat(service.discardDraft(7L, 44L, null, 20L, null, null).getOutcome()).isEqualTo("CONFLICT");
        when(history.wasReopened(44L)).thenReturn(true);
        assertThat(service.discardDraft(7L, 44L, null, 21L, null, null).getOutcome()).isEqualTo("CONFLICT");
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).delete(draft);
    }

    @Test
    void anEditedDraftWhoseEarlierSaveWasNeverAnsweredCanStillBeDropped() {
        FormSubmission draft = new FormSubmission();
        draft.setId(44L);
        draft.setUpdatedAt(21L);
        draft.setDraftClientActionId("first-save");
        draft.setReportedByUserId(7L);
        draft.setStatus(FormSubmissionStatus.DRAFT);
        when(repository.findById(44L)).thenReturn(Optional.of(draft));
        when(access.requireVisibleForUpdate(7L, 44L)).thenReturn(draft);

        assertThat(service.discardDraft(7L, 44L, null, 20L, "edited", java.util.List.of("other")).getOutcome()).isEqualTo("CONFLICT");
        assertThat(service.discardDraft(7L, 44L, null, 20L, "edited", java.util.List.of("other", "first-save")).getOutcome()).isEqualTo("OK");
        verify(repository).delete(draft);
    }

    @Test
    void aLocalIdThatWasNeverStoredIsNotFound() {
        when(repository.findByReportedByUserIdAndLocalId(7L, "missing")).thenReturn(Optional.empty());

        var result = service.discardDraft(7L, null, "missing", null, null, null);

        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_NOT_FOUND);
    }
}
