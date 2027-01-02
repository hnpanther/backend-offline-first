package com.hnp.backendofflinefirst.controller.integration;

import com.hnp.backendofflinefirst.domain.IntegrationFormQuery;
import com.hnp.backendofflinefirst.domain.IntegrationLogSheetQuery;
import com.hnp.backendofflinefirst.dto.integration.IntegrationFormSubmissionDetail;
import com.hnp.backendofflinefirst.dto.integration.IntegrationFormSubmissionSummary;
import com.hnp.backendofflinefirst.dto.integration.IntegrationPage;
import com.hnp.backendofflinefirst.security.IntegrationApiKeyFilter;
import com.hnp.backendofflinefirst.security.IntegrationClient;
import com.hnp.backendofflinefirst.service.ApiKeyScopeService;
import com.hnp.backendofflinefirst.service.IntegrationFormSubmissionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The integration API's form filings (V68): finished filings by date range, and one by id.
 *
 * <p>No {@code @PreAuthorize}, for the reason {@link IntegrationLogSheetController} gives: the gate
 * is the {@code /integration/**} filter chain, which no user can pass. What a key may read is its
 * form scope, read per request; a key with none is answered 403 on both endpoints.
 */
@RestController
@RequestMapping("/integration/v1/form-submissions")
@RequiredArgsConstructor
@Tag(name = "Integration API",
        description = "Read-only access to finished log sheets and form filings for third-party systems. "
                + "Authenticated with an API key in the X-API-Key header — never a user session or a JWT.")
public class IntegrationFormSubmissionController {

    private final IntegrationFormSubmissionService formSubmissionService;
    private final ApiKeyScopeService apiKeyScopeService;

    /** The same zone and the same page limits as the log-sheet list — one setting for both. */
    @Value("${app.integration.default-zone:Asia/Tehran}")
    private String defaultZone;

    @Value("${app.integration.max-page-size:200}")
    private int configuredMaxPageSize;

    @Value("${app.integration.default-page-size:50}")
    private int configuredDefaultPageSize;

    private IntegrationLogSheetQuery.PageLimits pageLimits;

    @jakarta.annotation.PostConstruct
    void resolvePageLimits() {
        // Clamped by the same rule as the log-sheet list; that controller already logs a clamp.
        pageLimits = IntegrationLogSheetQuery.PageLimits.of(configuredDefaultPageSize, configuredMaxPageSize);
    }

    @Operation(summary = "List finished form filings in a date range",
            description = """
                    Returns form filings whose window timestamp falls in the half-open range
                    [from, to), oldest first with the id as the tie-break. The window is on
                    submittedAt unless window=UPDATED, which is what an incremental pull uses.

                    Only finished filings are ever returned — SUBMITTED, APPROVED and VOIDED. A draft,
                    including a filing reopened for correction, is never published.

                    403 when the key may read no form at all; a form outside the key's list simply
                    matches nothing.
                    """)
    @GetMapping
    public IntegrationPage<IntegrationFormSubmissionSummary> list(
            @Parameter(description = "Start of the range, inclusive. ISO-8601 (2026-08-01T00:00:00Z), "
                    + "or a plain date (2026-08-01) meaning midnight in the plant zone.", required = true)
            @RequestParam String from,

            @Parameter(description = "End of the range, EXCLUSIVE. Same formats as 'from'.", required = true)
            @RequestParam String to,

            @Parameter(description = "Which timestamp the range is on: SUBMITTED (the default — when the "
                    + "filing was last finally submitted) or UPDATED (its last change of any kind: a "
                    + "resubmission, an approval, a void).")
            @RequestParam(required = false) String window,

            @Parameter(description = "Comma-separated statuses. Allowed: SUBMITTED, APPROVED, VOIDED. "
                    + "Omit for SUBMITTED and APPROVED.")
            @RequestParam(required = false) String statuses,

            @Parameter(description = "Form id(s), comma-separated.")
            @RequestParam(required = false) String formId,

            @Parameter(description = "Form code(s), comma-separated, case-insensitive. A code that names "
                    + "no form matches nothing.")
            @RequestParam(required = false) String formCode,

            @Parameter(description = "Filing unit(s), comma-separated — the unit the filing was made for.")
            @RequestParam(required = false) String unitId,

            @Parameter(description = "Asset id(s), comma-separated. Matches a filing whose answers name one "
                    + "of them in an equipment field, including the equipment of a line.")
            @RequestParam(required = false) String assetId,

            @Parameter(description = "The 'next' of the previous page, unchanged, with the same range and "
                    + "filters. Prefer it to 'page': a row that changes while you page leaves the window, "
                    + "and a page number then skips another one.")
            @RequestParam(required = false) String after,

            @Parameter(description = "Zero-based page index. Default 0. Not together with 'after'.")
            @RequestParam(required = false) Integer page,

            @Parameter(description = "Rows per page. Same default and maximum as the log-sheet list; "
                    + "the effective size is returned in the response.")
            @RequestParam(required = false) Integer size,

            @Parameter(hidden = true) @AuthenticationPrincipal IntegrationClient client,
            HttpServletRequest request) {

        IntegrationFormQuery query = IntegrationFormQuery.parse(
                IntegrationFormQuery.Params.builder()
                        .from(from)
                        .to(to)
                        .window(window)
                        .statuses(statuses)
                        .formId(formId)
                        .formCode(formCode)
                        .unitId(unitId)
                        .assetId(assetId)
                        .after(after)
                        .page(page)
                        .size(size)
                        .build(),
                ZoneId.of(defaultZone), pageLimits);
        IntegrationPage<IntegrationFormSubmissionSummary> result =
                formSubmissionService.search(query, apiKeyScopeService.formScopeOf(client));
        request.setAttribute(IntegrationApiKeyFilter.RESULT_COUNT_ATTRIBUTE, result.items().size());
        return result;
    }

    @Operation(summary = "Full detail of one finished form filing",
            description = """
                    Returns the filing, its fields as frozen onto it, every answer, the attachments as
                    metadata only, and its review history.

                    404 for an id that does not exist, for a draft, and for a filing of a form outside
                    this key's list; the three are deliberately indistinguishable.
                    """)
    @GetMapping("/{id}")
    public IntegrationFormSubmissionDetail detail(@PathVariable Long id,
                                                  @Parameter(hidden = true) @AuthenticationPrincipal IntegrationClient client,
                                                  HttpServletRequest request) {
        IntegrationFormSubmissionDetail detail = formSubmissionService
                .findDetail(id, apiKeyScopeService.formScopeOf(client))
                .orElseThrow(() -> new IntegrationNotFoundException("No finished form filing with id " + id + "."));
        request.setAttribute(IntegrationApiKeyFilter.RESULT_COUNT_ATTRIBUTE, detail.values().size());
        return detail;
    }
}
