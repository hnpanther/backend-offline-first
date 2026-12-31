package com.hnp.backendofflinefirst.controller.integration;

import com.hnp.backendofflinefirst.security.IntegrationClient;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestStatusService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The integration API's one write (V71): a target system reporting what became of a request a
 * maintenance need sent it. No {@code @PreAuthorize}, for the reason
 * {@link IntegrationLogSheetController} gives; the key's own grant is checked by the service.
 */
@RestController
@RequestMapping("/integration/v1")
@RequiredArgsConstructor
@Tag(name = "Integration API")
public class IntegrationNeedRequestController {

    private final OutboundRequestStatusService statusService;

    @Operation(summary = "Report the status of a request a maintenance need sent",
            description = """
                    For a system that received a request (X-Event-Id is its id) and handles it later.
                    Body: {"state": "ACCEPTED" | "REJECTED" | "COMPLETED", "externalId", "url", "message"}
                    (externalId at most 100 characters, url and message 500). Requires a key allowed to
                    report (403 otherwise). Reporting the state the request already has answers 200 with
                    changed=false; a state that does not follow answers 409. Never changes the need.
                    """)
    @PostMapping("/need-requests/{id}/status")
    public OutboundRequestStatusService.Result report(
            @PathVariable String id,
            @RequestBody(required = false) OutboundRequestStatusService.Report report,
            @Parameter(hidden = true) @AuthenticationPrincipal IntegrationClient client) {
        return statusService.report(id, report, client);
    }
}
