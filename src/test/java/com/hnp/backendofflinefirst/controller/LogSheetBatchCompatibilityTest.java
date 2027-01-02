package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.dto.LogSheetBatchRequest;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.service.LogSheetService;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LogSheetBatchCompatibilityTest {
    @Test
    void legacyClientsRetryTheBatchAndCurrentClientsRetryOnlyTheAffectedItem() {
        var service = mock(LogSheetService.class);
        var request = new LogSheetBatchRequest();
        var results = List.of(new LogSheetSubmitResult("one", 1L, null, "SUBMITTED"),
                new LogSheetSubmitResult("two", 2L, null, "RETRY_LATER"));
        when(service.submitBatch(request.getLogSheets())).thenReturn(results);
        var controller = new LogSheetController(service, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(controller.submitBatch(request, false).getStatusCode().value()).isEqualTo(503);
        assertThat(controller.submitBatch(request, true).getBody()).containsExactlyElementsOf(results);
    }
}
