package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.support.TestPrincipals;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.logging.BusinessEventLogger;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogSheetServiceTest {

    @Mock LogSheetRepository logSheetRepository;
    @Mock LogSheetEntryRepository logSheetEntryRepository;
    @Mock AssetEntryRepository assetEntryRepository;
    @Mock LogSheetVoidSubmissionRepository voidSubmissionRepository;
    @Mock LogSheetActionLogger actionLogger;
    @Mock OperationalUnitScopeService scopeService;
    @Mock BusinessEventLogger businessEventLogger;
    @Mock LogSheetFieldDefinitionsService fieldDefinitionsService;
    @Mock(lenient = true) LogSheetEntryRevisionService revisionService;
    // Asset status propagation. Lenient because these cases assert log-sheet lifecycle
    // behaviour, not what happens to the assets afterwards — that has its own integration
    // test where the real service runs against a real database.
    @Mock(lenient = true) AssetStatusRequestService assetStatusRequestService;
    @Mock(lenient = true) com.hnp.backendofflinefirst.service.alarm.AlarmQueue alarmQueue;
    /**
     * The batch endpoints wrap each item in a transaction of its own (finding 18e), so the service
     * needs a transaction manager even here. Stubbed to hand back a status object rather than
     * mocked away, because that is what makes {@code TransactionTemplate} actually run the
     * callback — without it every batch result would be null and every assertion in this file
     * would fail for a reason that has nothing to do with what it is testing.
     */
    @Mock PlatformTransactionManager transactionManager;
    /**
     * Lookup answers are stamped on every write path (roadmap §31). These cases carry none, so the
     * stamper hands the answers back as they are — what the real one does for a form with no
     * lookup field. Its behaviour has its own tests against a real database.
     */
    @Mock(lenient = true) LookupAnswerService lookupAnswerService;
    @Mock(lenient = true) AssetAnswerService assetAnswerService;

    /**
     * Issue B-04: a void is recorded only for somebody with a claim on the sheet. Every case
     * here is the sheet's own operator or a plant-wide actor, so the claim holds by default; the
     * cases about a caller with no claim stub it false themselves.
     */
    @Mock(lenient = true) LogSheetAccessService logSheetAccessService;

    @Mock com.hnp.backendofflinefirst.excuse.service.RoundExcuses roundExcuses;
    @Mock com.hnp.backendofflinefirst.deviceclock.service.DeviceClockReports clockReports;
    @Mock RoundAnswerWriter roundAnswerWriter;
    @InjectMocks LogSheetService logSheetService;

    @org.junit.jupiter.api.BeforeEach
    void callersHaveAClaimOnTheirSheet() {
        lenient().when(logSheetAccessService.canView(any())).thenReturn(true);
        // The same row, whether an action reads it or locks it.
        lenient().when(logSheetRepository.lockById(any())).thenAnswer(inv -> logSheetRepository.findById(inv.getArgument(0)));
    }

    /**
     * The web writers read only the entries a save names (roadmap §8c). These cases stub the
     * sheet's entries once, as before; the named read answers from that same list.
     */
    @org.junit.jupiter.api.BeforeEach
    void theNamedEntryReadAnswersFromTheSheetsEntries() {
        lenient().when(logSheetEntryRepository.findByLogSheetIdAndIdInOrderByIdAsc(anyLong(), anyCollection()))
                .thenAnswer(inv -> {
                    java.util.Collection<?> ids = inv.getArgument(1);
                    return logSheetEntryRepository.findByLogSheetId(inv.getArgument(0)).stream()
                            .filter(e -> ids.contains(e.getId()))
                            .sorted(java.util.Comparator.comparing(LogSheetEntry::getId))
                            .toList();
                });
    }

    @org.junit.jupiter.api.BeforeEach
    void perItemTransactionsRunTheirCallback() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(lookupAnswerService.stamp(any(), any(), any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(assetAnswerService.stamp(any(), any(), any())).thenAnswer(i -> i.getArgument(0));
    }

    @org.junit.jupiter.api.BeforeEach
    void defaultFieldDefinitions() {
        // Entries need a classId + matching field keys; empty schema strips all formData.
        lenient().when(fieldDefinitionsService.resolveForEntries(any(), any())).thenReturn(List.of(
                toField("temp", false),
                toField("pressure", false),
                toField("temperature", false)));
        lenient().when(assetEntryRepository.findAllById(any())).thenReturn(List.of());
        lenient().when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(1);
        lenient().when(logSheetRepository.expireIfStillOpenAndOverdue(any(), anyLong(), any(), anyCollection()))
                .thenReturn(1);
    }

    /**
     * Finding 18e: one item that throws must not take the batch with it.
     *
     * <p>Before the per-item transaction boundary, the exception left {@code submitBatch} itself,
     * so the device received no results at all — not even for the items that had already been
     * decided — and an item that threw deterministically made the whole queue undeliverable for
     * the life of the tablet.
     *
     * <p>The two survivors here are replays, which is the cheapest outcome to arrange that still
     * proves the loop kept going: each is decided before any repository is touched.
     */
    @Test
    void oneItemThatThrowsDoesNotTakeTheRestOfTheBatchWithIt() {
        LogSheetDto first = new LogSheetDto();
        first.setLocalId("local-1");
        first.setClientActionId("replay-1");
        LogSheetDto poison = new LogSheetDto();
        poison.setLocalId("local-2");
        poison.setServerId(77L);
        LogSheetDto third = new LogSheetDto();
        third.setLocalId("local-3");
        third.setClientActionId("replay-3");

        // Issue B-03: a replay is answered with what its key was recorded on — a COMPLETE here.
        authenticateOperator(100L);
        first.setServerId(1L);
        third.setServerId(1L);
        mockCompletionReceipt("replay-1");
        mockCompletionReceipt("replay-3");
        when(logSheetRepository.findById(77L)).thenThrow(new IllegalStateException("connection reset"));

        List<LogSheetSubmitResult> results =
                logSheetService.submitBatch(List.of(first, poison, third));

        assertThat(results).extracting(LogSheetSubmitResult::getOutcome)
                .containsExactly("DUPLICATE", "ERROR", "DUPLICATE");
        assertThat(results).extracting(LogSheetSubmitResult::getLocalId)
                .containsExactly("local-1", "local-2", "local-3");
        // The device needs the failure named against the row that caused it, or it cannot show
        // the operator which round is stuck.
        assertThat(results.get(1).getServerId()).isEqualTo(77L);
        assertThat(results.get(1).getError()).isNotNull();
    }

    private void mockCompletionReceipt(String key) {
        var row = new com.hnp.backendofflinefirst.entity.LogSheetActionLog();
        row.setLogSheetId(1L);
        row.setActorUserId(100L);
        row.setAction(LogSheetActionType.COMPLETE);
        row.setPayloadHash(VoidPayloadFingerprint.of(List.of(), null));
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(assignedSheet(100L, 123L)));
        when(actionLogger.receipt(key)).thenReturn(Optional.of(row));
    }

    @Test
    void classifiesWrappedConnectionAndSerializationFailuresWithoutRetryingIntegrityErrors() {
        for (String state : List.of("08006", "40001", "40P01", "55P03")) {
            assertThat(LogSheetService.isRetryableStorageFailure(
                    new RuntimeException(new java.sql.SQLException("temporary", state)))).isTrue();
        }
        assertThat(LogSheetService.isRetryableStorageFailure(new java.sql.SQLException("unique", "23505"))).isFalse();
    }

    /**
     * R-65. The tablet pushes the readings of an expired round once per edit, so an answer that says
     * «refused» for a passing fault is the last the server hears of them.
     */
    @Test
    void aPassingFaultOnAProgressPushIsAnsweredWithSendItAgain() {
        authenticateOperator(100L);
        for (var expected : Map.of("40P01", "RETRY_LATER", "23505", "RETRY_LATER", "22P05", "ERROR").entrySet()) {
            when(logSheetRepository.findById(77L)).thenThrow(new RuntimeException(
                    new java.sql.SQLException("storage", expected.getKey())));
            var item = new com.hnp.backendofflinefirst.dto.LogSheetProgressItem();
            item.setLocalId("local-1");
            item.setServerId(77L);

            assertThat(logSheetService.saveProgressBatch(List.of(item)))
                    .singleElement().extracting("outcome").isEqualTo(expected.getValue());
            org.mockito.Mockito.reset(logSheetRepository);
            callersHaveAClaimOnTheirSheet();
        }
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private LogSheetEntry sheetEntry(Long logSheetId, Long assetId) {
        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(assetId);
        entry.setLogSheetId(logSheetId);
        entry.setAssetId(assetId);
        entry.setClassId(7L);
        entry.setFormData(new HashMap<>());
        return entry;
    }

    private void authenticateOperator(Long userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername("user-" + userId);
        user.setPersonnelCode("PC-" + java.util.UUID.randomUUID());
        user.setPasswordHash("x");
        AppUserDetails principal = TestPrincipals.of(user, Set.of("OPERATOR"), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private LogSheet assignedSheet(Long assignee, Long dueAt) {
        LogSheet s = new LogSheet();
        s.setId(1L);
        s.setOperationalUnitId(10L);
        s.setStatus(LogSheetStatus.IN_PROGRESS);
        s.setAssigneeUserId(assignee);
        s.setDueAt(dueAt);
        return s;
    }

    @Test
    void submitCompletesSheetForAssignee() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getError()).isNull();
        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        verify(logSheetRepository).submitIfStillCompletable(
                eq(1L), eq(100L), anyLong(), anyLong(), anyLong(), any(), any(),
                eq(LogSheetStatus.SUBMITTED), anyCollection(), eq(100L));
    }

    @Test
    void submitRejectedWhenCompletedAfterDue() {
        authenticateOperator(100L);
        long due = System.currentTimeMillis() - 3_600_000L; // already past
        LogSheet s = assignedSheet(100L, due);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis()); // after due

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("EXPIRED");
        verify(logSheetRepository).expireIfStillOpenAndOverdue(
                eq(1L), anyLong(), eq(LogSheetStatus.EXPIRED), anyCollection());
        verify(logSheetRepository, never()).submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class));
    }

    @Test
    void submitFailsAtomicallyWhenConcurrentExpiryWinsAfterDue() {
        authenticateOperator(100L);
        long due = System.currentTimeMillis() + 3_600_000L;
        LogSheet s = assignedSheet(100L, due);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(0);
        LogSheet expired = assignedSheet(100L, due);
        expired.setStatus(LogSheetStatus.EXPIRED);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s), Optional.of(expired));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("EXPIRED");
    }

    /**
     * A supervisor cancels the sheet (assignee unchanged) between the operator's device
     * pulling it and syncing a completion. Cancellation must be reported as its own distinct
     * outcome, not fall through to the generic "deadline has passed" (EXPIRED) message —
     * the assignee still matches, so without an explicit CANCELLED check this would otherwise
     * hit the same fallback as a genuinely expired sheet. The operator's filled-in data must
     * not be silently discarded — it is preserved as a void submission (same mechanism as the
     * "completed by someone else" case) so a supervisor can review it later.
     */
    @Test
    void submitReturnsCancelledWhenSheetWasCancelledAndPreservesTheOperatorsData() {
        authenticateOperator(100L);
        long due = System.currentTimeMillis() + 3_600_000L;
        LogSheet open = assignedSheet(100L, due);
        LogSheet cancelled = assignedSheet(100L, due);
        cancelled.setStatus(LogSheetStatus.CANCELLED);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(open), Optional.of(cancelled));
        when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(0);
        when(voidSubmissionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(sheetEntry(1L, 42L)));

        LogSheetEntryDto entryDto = new LogSheetEntryDto();
        entryDto.setAssetId(42L);
        entryDto.setFormData(Map.of("temp", 22));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-cancelled");
        dto.setCompletedAt(System.currentTimeMillis());
        dto.setClientActionId("client-cancelled-1");
        dto.setEntries(List.of(entryDto));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("CANCELLED");
        assertThat(results.get(0).getError()).isEqualTo("This log sheet was cancelled.");

        ArgumentCaptor<LogSheetVoidSubmission> captor = ArgumentCaptor.forClass(LogSheetVoidSubmission.class);
        verify(voidSubmissionRepository).save(captor.capture());
        LogSheetVoidSubmission saved = captor.getValue();
        assertThat(saved.getLogSheetId()).isEqualTo(1L);
        assertThat(saved.getSubmittedByUserId()).isEqualTo(100L);
        assertThat(saved.getReason()).isEqualTo("This log sheet was cancelled.");
        assertThat(saved.getPayload()).isNotEmpty();

        verify(actionLogger).record(eq(1L), eq(LogSheetActionType.SUPERSEDE), eq(ActionSource.MOBILE),
                eq(100L), isNull(), isNull(), anyLong(), eq("client-cancelled-1"));
        // The sheet itself is never mutated — only the void-submission audit record is written.
        verify(logSheetRepository, never()).save(any());
    }

    @Test
    void submitReturnsSupersededWhenAtomicCompletionLosesToTakeover() {
        authenticateOperator(100L);
        long due = System.currentTimeMillis() + 3_600_000L;
        LogSheet open = assignedSheet(100L, due);
        LogSheet takenOver = assignedSheet(300L, due);
        takenOver.setStatus(LogSheetStatus.IN_PROGRESS);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(open), Optional.of(takenOver));
        when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(0);
        when(voidSubmissionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-stale");
        dto.setCompletedAt(System.currentTimeMillis());
        dto.setClientActionId("client-stale-takeover");

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUPERSEDED");
        assertThat(results.get(0).getError()).contains("no longer assigned");
        verify(voidSubmissionRepository).save(any());
        verify(logSheetEntryRepository, never()).save(any());
    }

    @Test
    void submitBySomeoneOtherThanAssigneeIsSuperseded() {
        authenticateOperator(999L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUPERSEDED");
        assertThat(s.getStatus()).isEqualTo(LogSheetStatus.IN_PROGRESS); // authoritative sheet untouched
    }

    @Test
    void lateOperatorSyncAfterSupervisorCompletionIsSuperseded() {
        // Supervisor already completed via takeover: sheet is SUBMITTED by supervisor (300).
        authenticateOperator(100L);
        LogSheet s = assignedSheet(300L, System.currentTimeMillis());
        s.setStatus(LogSheetStatus.SUBMITTED);
        s.setCompletedByUserId(300L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis() - 10_000L);

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUPERSEDED");
        assertThat(s.getCompletedByUserId()).isEqualTo(300L); // not overwritten
    }

    @Test
    void completedWithinWindowButSyncedLateIsAccepted() {
        authenticateOperator(100L);
        long due = System.currentTimeMillis() - 86_400_000L;   // deadline was yesterday
        LogSheet s = assignedSheet(100L, due);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(due - 60_000L); // finished offline before the deadline, synced now

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        verify(logSheetRepository).submitIfStillCompletable(
                eq(1L), eq(100L), eq(due - 60_000L), anyLong(), anyLong(), any(), any(),
                eq(LogSheetStatus.SUBMITTED), anyCollection(), eq(100L));
    }

    @Test
    void completedBeforeDueAcceptedEvenWhenServerMarkedExpired() {
        authenticateOperator(100L);
        long due = System.currentTimeMillis() - 86_400_000L;
        LogSheet s = assignedSheet(100L, due);
        s.setStatus(LogSheetStatus.EXPIRED);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(due - 60_000L);

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        verify(logSheetRepository).submitIfStillCompletable(
                eq(1L), eq(100L), eq(due - 60_000L), anyLong(), anyLong(), any(), any(),
                eq(LogSheetStatus.SUBMITTED), anyCollection(), eq(100L));
    }

    @Test
    void replayedOfflineSubmitIsIdempotent() {
        authenticateOperator(100L);
        mockCompletionReceipt("client-action-1");

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setClientActionId("client-action-1");

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getError()).isNull();
        assertThat(results.get(0).getServerId()).isEqualTo(1L);
    }

    @Test
    void submitRejectedWhenSubmittedAssetNotOnLogSheet() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(sheetEntry(1L, 1L), sheetEntry(1L, 2L)));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setAssetName("Foreign pump");
        dto.setEntries(List.of(entry));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("ERROR");
        assertThat(results.get(0).getError()).contains("48");
        assertThat(s.getStatus()).isEqualTo(LogSheetStatus.IN_PROGRESS);
        verify(logSheetEntryRepository, never()).save(any());
        verify(logSheetEntryRepository, never()).deleteAll(anyCollection());
    }

    @Test
    void submitRejectsMixedValidAndForeignAssetsWithoutMutatingEntries() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));

        LogSheetEntry asset1 = sheetEntry(1L, 1L);
        asset1.setFormData(new HashMap<>(Map.of("temp", 5)));
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(asset1, sheetEntry(1L, 2L)));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());

        LogSheetEntryDto valid = new LogSheetEntryDto();
        valid.setAssetId(1L);
        valid.setFormData(Map.of("temp", 99));
        LogSheetEntryDto foreign = new LogSheetEntryDto();
        foreign.setAssetId(15L);
        foreign.setFormData(Map.of("temp", 88));
        dto.setEntries(List.of(valid, foreign));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("ERROR");
        assertThat(results.get(0).getError()).contains("15");
        assertThat(asset1.getFormData()).containsEntry("temp", 5);
        verify(logSheetEntryRepository, never()).save(any());
        verify(logSheetEntryRepository, never()).deleteAll(anyCollection());
    }

    @Test
    void submitWithNullEntriesCompletesWithoutTouchingEntries() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        dto.setEntries(null);

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        verify(logSheetEntryRepository, never()).save(any());
        verify(logSheetEntryRepository, never()).deleteAll(anyCollection());
    }

    @Test
    void submitWithEmptyEntriesCompletesWithoutTouchingEntries() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        dto.setEntries(List.of());

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        verify(logSheetEntryRepository, never()).save(any());
        verify(logSheetEntryRepository, never()).deleteAll(anyCollection());
    }

    @Test
    void submitUpdatesOnlyMatchingAssetFormData() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry asset1 = sheetEntry(1L, 1L);
        LogSheetEntry asset2 = sheetEntry(1L, 2L);
        asset2.setFormData(new HashMap<>(Map.of("pressure", 3)));
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(asset1, asset2));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());

        LogSheetEntryDto submitted = new LogSheetEntryDto();
        submitted.setAssetId(1L);
        submitted.setFormData(Map.of("temp", 31));
        dto.setEntries(List.of(submitted));

        logSheetService.submitBatch(List.of(dto));

        assertThat(asset1.getFormData()).containsEntry("temp", 31);
        assertThat(asset2.getFormData()).containsEntry("pressure", 3);
        verify(logSheetEntryRepository, times(1)).save(any(LogSheetEntry.class));
    }

    @Test
    void submitOmitsAssetWithoutRemovingServerEntry() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry asset1 = sheetEntry(1L, 1L);
        LogSheetEntry asset2 = sheetEntry(1L, 2L);
        LogSheetEntry asset3 = sheetEntry(1L, 3L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(asset1, asset2, asset3));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());

        LogSheetEntryDto submitted1 = new LogSheetEntryDto();
        submitted1.setAssetId(1L);
        submitted1.setFormData(Map.of("temp", 10));
        LogSheetEntryDto submitted2 = new LogSheetEntryDto();
        submitted2.setAssetId(2L);
        submitted2.setFormData(Map.of("temp", 20));
        dto.setEntries(List.of(submitted1, submitted2));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        assertThat(asset1.getFormData()).containsEntry("temp", 10);
        assertThat(asset2.getFormData()).containsEntry("temp", 20);
        assertThat(asset3.getFormData()).isEmpty();
        verify(logSheetEntryRepository, times(2)).save(any(LogSheetEntry.class));
        verify(logSheetEntryRepository, never()).deleteAll(any());
    }

    @Test
    void submitPersistsEntriesOnlyAfterSuccessfulAtomicCompletion() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(sheetEntry(1L, 48L)));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 10));
        dto.setEntries(List.of(entry));

        assertThat(logSheetService.submitBatch(List.of(dto)).get(0).getOutcome()).isEqualTo("SUBMITTED");

        InOrder order = inOrder(logSheetRepository, logSheetEntryRepository);
        order.verify(logSheetRepository).submitIfStillCompletable(
                eq(1L), eq(100L), anyLong(), anyLong(), anyLong(), any(), any(),
                eq(LogSheetStatus.SUBMITTED), anyCollection(), eq(100L));
        order.verify(logSheetEntryRepository).save(any(LogSheetEntry.class));
    }

    @Test
    void submitDoesNotPersistEntriesWhenAtomicCompletionLoses() {
        authenticateOperator(100L);
        long due = System.currentTimeMillis() + 3_600_000L;
        LogSheet open = assignedSheet(100L, due);
        LogSheet alreadySubmitted = assignedSheet(100L, due);
        alreadySubmitted.setStatus(LogSheetStatus.SUBMITTED);
        alreadySubmitted.setCompletedByUserId(100L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(open), Optional.of(alreadySubmitted));
        when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(0);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(sheetEntry(1L, 48L)));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-loser");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 20));
        dto.setEntries(List.of(entry));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUPERSEDED");
        verify(logSheetEntryRepository, never()).save(any());
    }

    @Test
    void webCompleteDoesNotPersistEntriesWhenAtomicCompletionLoses() {
        authenticate(100L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(0);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of());

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        logSheetService.completeFromWeb(1L, Map.of("10", Map.of("temp", 99))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot be completed");

        verify(logSheetEntryRepository, never()).save(any());
    }

    @Test
    void submitIgnoresTamperedEntryMetadata() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry existing = sheetEntry(1L, 101L);
        existing.setAssetName("Pump A");
        existing.setClassId(7L);
        existing.setNfcTagId("NFC-REAL");
        existing.setSubFunctionCode("SF-01");
        existing.setSubFunctionTag("TAG-01");
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());

        LogSheetEntryDto tampered = new LogSheetEntryDto();
        tampered.setAssetId(101L);
        tampered.setAssetName("Fake name");
        tampered.setClassId(999L);
        tampered.setNfcTagId("NFC-FAKE");
        tampered.setSubFunctionCode("SF-FAKE");
        tampered.setSubFunctionTag("TAG-FAKE");
        tampered.setFormData(Map.of("temp", 42));
        dto.setEntries(List.of(tampered));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        assertThat(existing.getAssetName()).isEqualTo("Pump A");
        assertThat(existing.getClassId()).isEqualTo(7L);
        assertThat(existing.getNfcTagId()).isEqualTo("NFC-REAL");
        assertThat(existing.getSubFunctionCode()).isEqualTo("SF-01");
        assertThat(existing.getSubFunctionTag()).isEqualTo("TAG-01");
        assertThat(existing.getFormData()).containsEntry("temp", 42);
    }

    @Test
    void submitStoresEntryTimestampsFromClient() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        LogSheetEntry existing = sheetEntry(1L, 48L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setAssetName("Pump");
        entry.setCreatedAt(1_700_000_000_000L);
        entry.setUpdatedAt(1_700_000_100_000L);
        dto.setEntries(List.of(entry));

        logSheetService.submitBatch(List.of(dto));

        assertThat(existing.getCreatedAt()).isEqualTo(1_700_000_000_000L);
        assertThat(existing.getUpdatedAt()).isEqualTo(1_700_000_100_000L);
        verify(logSheetEntryRepository).save(existing);
    }

    @Test
    void submitStoresPwaNfcEntrySourceAndFilledByUserIdByDefault() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        LogSheetEntry existing = sheetEntry(1L, 48L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 10));
        // manualEntry left null — the entry was captured via a real NFC scan.
        dto.setEntries(List.of(entry));

        logSheetService.submitBatch(List.of(dto));

        assertThat(existing.getEntrySource()).isEqualTo(LogSheetEntrySource.PWA_NFC);
        assertThat(existing.getFilledByUserId()).isEqualTo(100L);
    }

    @Test
    void submitStoresPwaManualEntrySourceWhenClientFlagsManualEntry() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        LogSheetEntry existing = sheetEntry(1L, 48L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 10));
        entry.setManualEntry(true);
        dto.setEntries(List.of(entry));

        logSheetService.submitBatch(List.of(dto));

        assertThat(existing.getEntrySource()).isEqualTo(LogSheetEntrySource.PWA_MANUAL);
        assertThat(existing.getFilledByUserId()).isEqualTo(100L);
    }

    /**
     * A mobile submit always resends every entry currently on the device, including ones the
     * submitter never opened — e.g. asset A was filled by operator1 before a reassignment, and
     * operator2 (now the assignee) resubmits the sheet without ever touching asset A. Before this
     * guard, the unconditional re-stamp on every submit silently reassigned asset A's reading to
     * operator2 and, since operator2's own device never locally marked it PWA_MANUAL, downgraded
     * an originally fault-report-driven manual entry to PWA_NFC. Reproduces the exact symptom
     * found on log sheet #8 in live testing (AGENTS.md gotcha #20).
     */
    @Test
    void submitPreservesOriginalAttributionWhenResubmittingUnchangedEntry() {
        authenticateOperator(200L);
        LogSheet s = assignedSheet(200L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        LogSheetEntry existing = sheetEntry(1L, 48L);
        existing.setFormData(new HashMap<>(Map.of("temp", 10)));
        existing.setEntrySource(LogSheetEntrySource.PWA_MANUAL);
        existing.setFilledByUserId(100L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 10)); // resent unchanged — operator2 never opened this asset
        // manualEntry deliberately left unset: operator2's device never locally recorded how
        // this entry was filled (it was never theirs), which is exactly what would wrongly
        // downgrade it to PWA_NFC without this guard.
        dto.setEntries(List.of(entry));

        logSheetService.submitBatch(List.of(dto));

        assertThat(existing.getEntrySource()).isEqualTo(LogSheetEntrySource.PWA_MANUAL);
        assertThat(existing.getFilledByUserId()).isEqualTo(100L);
    }

    @Test
    void submitReattributesEntryWhenDataActuallyChanges() {
        authenticateOperator(200L);
        LogSheet s = assignedSheet(200L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        LogSheetEntry existing = sheetEntry(1L, 48L);
        existing.setFormData(new HashMap<>(Map.of("temp", 10)));
        existing.setEntrySource(LogSheetEntrySource.PWA_MANUAL);
        existing.setFilledByUserId(100L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 99)); // genuinely edited by the new actor
        dto.setEntries(List.of(entry));

        logSheetService.submitBatch(List.of(dto));

        assertThat(existing.getEntrySource()).isEqualTo(LogSheetEntrySource.PWA_NFC);
        assertThat(existing.getFilledByUserId()).isEqualTo(200L);
    }

    @Test
    void webDraftSaveSetsCreatedAtOnFirstData() {
        authenticate(100L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(10L);
        entry.setLogSheetId(1L);
        entry.setClassId(7L);
        entry.setFormData(new HashMap<>());
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(entry));

        logSheetService.saveDraftFromWeb(1L, Map.of("10", Map.of("temp", 22)));

        assertThat(entry.getCreatedAt()).isNotNull();
        assertThat(entry.getUpdatedAt()).isNull();
    }

    @Test
    void webDraftSaveSetsUpdatedAtOnEdit() {
        authenticate(100L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(10L);
        entry.setLogSheetId(1L);
        entry.setClassId(7L);
        entry.setFormData(Map.of("temp", 20));
        entry.setCreatedAt(1_700_000_000_000L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(entry));

        logSheetService.saveDraftFromWeb(1L, Map.of("10", Map.of("temp", 25)));

        assertThat(entry.getCreatedAt()).isEqualTo(1_700_000_000_000L);
        assertThat(entry.getUpdatedAt()).isNotNull();
    }

    @Test
    void webDraftSaveStampsWebEntrySourceAndFilledByUserId() {
        authenticate(100L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(10L);
        entry.setLogSheetId(1L);
        entry.setClassId(7L);
        entry.setFormData(new HashMap<>());
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(entry));

        logSheetService.saveDraftFromWeb(1L, Map.of("10", Map.of("temp", 22)));

        assertThat(entry.getEntrySource()).isEqualTo(LogSheetEntrySource.WEB);
        assertThat(entry.getFilledByUserId()).isEqualTo(100L);
    }

    @Test
    void webDraftSavePreservesOriginalAttributionWhenValuesUnchanged() {
        authenticate(200L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(200L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(10L);
        entry.setLogSheetId(1L);
        entry.setClassId(7L);
        entry.setFormData(new HashMap<>(Map.of("temp", 22)));
        entry.setEntrySource(LogSheetEntrySource.PWA_MANUAL);
        entry.setFilledByUserId(100L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(entry));

        // A different actor resaves the sheet without changing this entry's own value.
        logSheetService.saveDraftFromWeb(1L, Map.of("10", Map.of("temp", 22)));

        assertThat(entry.getEntrySource()).isEqualTo(LogSheetEntrySource.PWA_MANUAL);
        assertThat(entry.getFilledByUserId()).isEqualTo(100L);
    }

    @Test
    void submitRejectedWhenRequiredFieldMissingOnFilledEntry() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        s.setFieldDefinitionsSnapshot(List.of(snapshotField("temp", true)));
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));

        LogSheetEntry existing = sheetEntry(1L, 48L);
        existing.setClassId(7L);
        existing.setAssetName("Pump Hall A");
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        com.hnp.backendofflinefirst.entity.AssetEntry asset = new com.hnp.backendofflinefirst.entity.AssetEntry();
        asset.setId(48L);
        asset.setAssetCode("PUMP-48");
        when(assetEntryRepository.findAllById(any())).thenReturn(List.of(asset));
        FieldDefinition temp = toField("temp", true);
        temp.setLabel("Temperature");
        FieldDefinition note = toField("note", false);
        note.setDataType("text");
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(temp, note));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("note", "started"));
        dto.setEntries(List.of(entry));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        // Distinct from the other rejections on purpose — see validateSubmittedFormData.
        assertThat(results.get(0).getOutcome()).isEqualTo("VALIDATION_ERROR");
        assertThat(results.get(0).getError()).contains("Pump Hall A");
        assertThat(results.get(0).getError()).contains("PUMP-48");
        assertThat(results.get(0).getError()).contains("Temperature");
        verify(logSheetEntryRepository, never()).save(any());
    }

    @Test
    void submitAllowsBlankAssetsWhenOnlySomeAreFilled() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry filled = sheetEntry(1L, 1L);
        filled.setClassId(7L);
        LogSheetEntry blank = sheetEntry(1L, 2L);
        blank.setClassId(7L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(filled, blank));
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(toField("temp", true)));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto filledDto = new LogSheetEntryDto();
        filledDto.setAssetId(1L);
        filledDto.setFormData(Map.of("temp", 42));
        LogSheetEntryDto blankDto = new LogSheetEntryDto();
        blankDto.setAssetId(2L);
        blankDto.setFormData(Map.of());
        dto.setEntries(List.of(filledDto, blankDto));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
    }

    @Test
    void submitAcceptedWhenValueMatchesSnapshotRules() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        s.setFieldDefinitionsSnapshot(List.of(snapshotField("temp", true)));
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry existing = sheetEntry(1L, 48L);
        existing.setClassId(7L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(toField("temp", true)));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 42));
        dto.setEntries(List.of(entry));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
    }

    @Test
    void submitStripsUnknownFormDataKeysBeforeSave() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry existing = sheetEntry(1L, 48L);
        existing.setClassId(7L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(toField("temperature", false)));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        Map<String, Object> submitted = new HashMap<>();
        submitted.put("temperature", 10);
        submitted.put("approvedBySupervisor", true);
        entry.setFormData(submitted);
        dto.setEntries(List.of(entry));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
        assertThat(existing.getFormData()).containsEntry("temperature", 10);
        assertThat(existing.getFormData()).doesNotContainKey("approvedBySupervisor");
    }

    @Test
    void webDraftStripsUnknownFormDataKeysBeforeSave() {
        authenticate(100L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(10L);
        entry.setLogSheetId(1L);
        entry.setClassId(7L);
        entry.setFormData(new HashMap<>());
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(entry));
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(toField("temp", false)));

        Map<String, Object> submitted = new HashMap<>();
        submitted.put("temp", 22);
        submitted.put("approvedBySupervisor", true);
        logSheetService.saveDraftFromWeb(1L, Map.of("10", submitted));

        assertThat(entry.getFormData()).containsEntry("temp", 22);
        assertThat(entry.getFormData()).doesNotContainKey("approvedBySupervisor");
    }

    @Test
    void submitAllowsValuesOutsideDangerRange() {
        authenticateOperator(100L);
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(1);

        FieldDefinition temp = toField("temp", false);
        temp.setValidation(FieldValidationSupport.build("number", null, 20.0, 80.0, 10.0, 90.0, null, null));
        LogSheetEntry existing = sheetEntry(1L, 48L);
        existing.setClassId(7L);
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(existing));
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(temp));

        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(1L);
        dto.setLocalId("local-1");
        dto.setCompletedAt(System.currentTimeMillis());
        LogSheetEntryDto entry = new LogSheetEntryDto();
        entry.setAssetId(48L);
        entry.setFormData(Map.of("temp", 95));
        dto.setEntries(List.of(entry));

        List<LogSheetSubmitResult> results = logSheetService.submitBatch(List.of(dto));

        assertThat(results.get(0).getOutcome()).isEqualTo("SUBMITTED");
    }

    @Test
    void webCompleteRejectedWhenRequiredFieldMissingOnFilledEntry() {
        authenticate(100L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));

        LogSheetEntry entry = new LogSheetEntry();
        entry.setId(10L);
        entry.setLogSheetId(1L);
        entry.setAssetId(48L);
        entry.setClassId(7L);
        entry.setFormData(new HashMap<>());
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(entry));
        FieldDefinition temp = toField("temp", true);
        FieldDefinition note = toField("note", false);
        note.setDataType("text");
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(temp, note));

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        logSheetService.completeFromWeb(1L, Map.of("10", Map.of("note", "started"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("temp");
    }

    @Test
    void webCompleteAllowsBlankAssetsAmongFilledOnes() {
        authenticate(100L, "SENIOR_OPERATOR");
        LogSheet s = assignedSheet(100L, System.currentTimeMillis() + 3_600_000L);
        when(logSheetRepository.findById(1L)).thenReturn(Optional.of(s));
        lenient().when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logSheetRepository.submitIfStillCompletable(
                any(), any(), anyLong(), anyLong(), anyLong(), any(), any(), any(), anyCollection(), nullable(Long.class)))
                .thenReturn(1);

        LogSheetEntry filled = new LogSheetEntry();
        filled.setId(10L);
        filled.setLogSheetId(1L);
        filled.setAssetId(1L);
        filled.setClassId(7L);
        filled.setFormData(new HashMap<>());
        LogSheetEntry blank = new LogSheetEntry();
        blank.setId(11L);
        blank.setLogSheetId(1L);
        blank.setAssetId(2L);
        blank.setClassId(7L);
        blank.setFormData(new HashMap<>());
        when(logSheetEntryRepository.findByLogSheetId(1L)).thenReturn(List.of(filled, blank));
        when(fieldDefinitionsService.resolveForEntries(eq(s), any())).thenReturn(List.of(toField("temp", true)));

        LogSheet result = logSheetService.completeFromWeb(1L, Map.of(
                "10", Map.of("temp", 22),
                "11", Map.of()));

        assertThat(result).isNotNull();
        verify(logSheetRepository).submitIfStillCompletable(
                eq(1L), any(), anyLong(), anyLong(), anyLong(), any(), any(),
                eq(LogSheetStatus.SUBMITTED), anyCollection(), eq(100L));
    }

    private FieldDefinitionSnapshot snapshotField(String key, boolean required) {
        FieldDefinitionSnapshot snap = new FieldDefinitionSnapshot();
        snap.setClassId(7L);
        snap.setKey(key);
        snap.setDataType("number");
        snap.setRequired(required);
        return snap;
    }

    private FieldDefinition toField(String key, boolean required) {
        FieldDefinition fd = new FieldDefinition();
        fd.setClassId(7L);
        fd.setKey(key);
        fd.setDataType("number");
        fd.setRequired(required);
        return fd;
    }

    private void authenticate(Long userId, String role) {
        User user = new User();
        user.setId(userId);
        user.setUsername("user-" + userId);
        user.setPersonnelCode("PC-" + java.util.UUID.randomUUID());
        user.setPasswordHash("x");
        AppUserDetails principal = TestPrincipals.of(user, Set.of(role), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    @Test
    void submitBatchRejectsBatchLargerThanTheConfiguredMax() {
        List<LogSheetDto> oversized = java.util.stream.IntStream.rangeClosed(1, 501)
                .mapToObj(i -> {
                    LogSheetDto dto = new LogSheetDto();
                    dto.setServerId((long) i);
                    dto.setLocalId("local-" + i);
                    return dto;
                })
                .toList();

        assertThatThrownBy(() -> logSheetService.submitBatch(oversized))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximum allowed is 500");

        verifyNoInteractions(logSheetRepository);
    }
}
