package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.ClientFeatures;
import com.hnp.backendofflinefirst.domain.ClientUpgradeRequiredException;
import com.hnp.backendofflinefirst.dto.ApiErrorResponse;
import com.hnp.backendofflinefirst.dto.FormDefinitionDto;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.FormHistoryPage;
import com.hnp.backendofflinefirst.dto.FormSubmissionDto;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.FormField;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.FormAccessService;
import com.hnp.backendofflinefirst.service.FormCatalogService;
import com.hnp.backendofflinefirst.service.FormHistoryService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Mobile API for ad-hoc field forms (carrier 3). Separate from log-sheet sync.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class FormApiController {

    private final FormCatalogService catalog;
    private final FormHistoryService history;
    private final FormAccessService formAccessService;
    private final FormSubmissionService formSubmissionService;
    private final FormFieldService formFieldService;
    private final AssetFieldQueryService assetFieldQueryService;
    private final AssetAccessService assetAccessService;
    private final com.hnp.backendofflinefirst.service.FormAssetCardService assetCards;
    private final com.hnp.backendofflinefirst.service.TabletVisibility tabletVisibility;

    @GetMapping("/forms")
    @PreAuthorize("hasAuthority('GET:/api/forms')")
    public List<FormDefinitionDto> listFillable() {
        return catalog.fillable(SecurityUtils.currentUserId(), null);
    }

    @GetMapping("/forms/{id}")
    @PreAuthorize("hasAuthority('GET:/api/forms/{id}')")
    public FormDefinitionDto getFillable(@PathVariable Long id) {
        return catalog.fillable(SecurityUtils.currentUserId(), id).stream().findFirst()
                .orElseThrow(() -> new AccessDeniedException("Form is not available for filling."));
    }

    /**
     * Equipment picker for an asset field. A query searches; without one, an offline-capable
     * field returns the next directory page. Reuses the form-read authority. Lookup sync is
     * a different route and is not called from here.
     */
    @GetMapping("/forms/{id}/fields/{key}/assets")
    @PreAuthorize("hasAuthority('GET:/api/forms/{id}')")
    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Object assetField(@PathVariable Long id,
                             @PathVariable String key,
                             @RequestParam(required = false) String q,
                             @RequestParam(required = false) String column,
                             @RequestParam(defaultValue = "0") long afterId,
                             @RequestParam(required = false) String knownRevision,
                             @RequestParam(required = false) Integer limit) {
        formAccessService.requireFillableForm(SecurityUtils.currentUserId(), id);
        FormField field = formFieldService.requireActiveField(id, key);
        var target = com.hnp.backendofflinefirst.domain.LineGroups.searchTarget(
                field.getDataType(), field.getValidation(), column);
        if (target == null) {
            throw new AccessDeniedException("Form is not available for filling.");
        }
        var units = assetAccessService.visibleUnitIds();
        if (q != null && !q.isBlank()) {
            return assetFieldQueryService.search(target.dataType(), target.validation(), units, q,
                    limit == null ? AssetFieldQueryService.SEARCH_LIMIT : limit);
        }
        String revision = SecurityUtils.currentUserId() + "/" + assetFieldQueryService.directoryRevision();
        if (afterId == 0 && revision.equals(knownRevision)) return java.util.Map.of("unchanged", true, "revision", revision);
        var page = assetFieldQueryService.directory(target.dataType(), target.validation(), units, afterId,
                limit == null ? AssetFieldQueryService.DIRECTORY_LIMIT : limit);
        return java.util.Map.of("assets", page.assets(), "definitions", page.definitions(),
                "assetDefinitions", page.assetDefinitions(), "hasMore", page.hasMore(),
                "nextAfterId", page.nextAfterId(), "revision", revision);
    }

    /** What is known about the equipment just chosen in this field (V92); asked while online, never kept on the tablet. */
    @GetMapping("/forms/{id}/fields/{key}/assets/{assetId}/card")
    @PreAuthorize("hasAuthority('GET:/api/forms/{id}/fields/{key}/assets/{assetId}/card')")
    public ResponseEntity<com.hnp.backendofflinefirst.dto.FormAssetCardDto> assetCard(@PathVariable Long id, @PathVariable String key,
                                                                                      @PathVariable Long assetId) {
        formAccessService.requireFillableForm(SecurityUtils.currentUserId(), id);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(assetCards.card(id, key, assetId, tabletVisibility.showsAssetHistory()));
    }

    /** «سوابق بیشتر» of that equipment; the cursor and {@code source} are those of a round's history. */
    @GetMapping("/forms/{id}/fields/{key}/assets/{assetId}/history")
    @PreAuthorize("hasAuthority('GET:/api/forms/{id}/fields/{key}/assets/{assetId}/history')")
    public ResponseEntity<com.hnp.backendofflinefirst.dto.AssetCardDto.HistoryPage> assetHistory(
            @PathVariable Long id, @PathVariable String key, @PathVariable Long assetId,
            @RequestParam(required = false) Long beforeAt, @RequestParam(required = false) Long beforeSheetId,
            @RequestParam(required = false) Long beforeFilingId, @RequestParam(required = false) String source,
            @RequestParam(required = false) Integer limit) {
        tabletVisibility.requireAssetHistory();
        formAccessService.requireFillableForm(SecurityUtils.currentUserId(), id);
        var from = com.hnp.backendofflinefirst.domain.ReadingSource.parse(source, com.hnp.backendofflinefirst.domain.ReadingSource.ROUND);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(assetCards.history(id, key, assetId, beforeAt, beforeSheetId, beforeFilingId, from, limit));
    }

    /** Parameters of the asset named by an asset-parameter line group. */
    @GetMapping("/forms/{id}/fields/{key}/parameters")
    @PreAuthorize("hasAuthority('GET:/api/forms/{id}')")
    public List<AssetFieldQueryService.ClassParameter> parameters(@PathVariable Long id,
                                                                 @PathVariable String key,
                                                                 @RequestParam Long assetId) {
        formAccessService.requireFillableForm(SecurityUtils.currentUserId(), id);
        FormField group = formFieldService.requireActiveField(id, key);
        String assetKey = com.hnp.backendofflinefirst.domain.LineGroups.assetFieldKey(group.getValidation());
        FormField asset = assetKey == null ? null : formFieldService.requireActiveField(id, assetKey);
        if (asset == null || !com.hnp.backendofflinefirst.domain.LineGroups.isAssetParameters(group.getValidation())) {
            return List.of();
        }
        var resolved = assetFieldQueryService.resolve(asset.getDataType(), asset.getValidation(),
                assetAccessService.visibleUnitIds(),
                com.hnp.backendofflinefirst.domain.AssetValues.parse("id:" + assetId));
        if (resolved == null) {
            return List.of();
        }
        return assetFieldQueryService.parametersOf(resolved);
    }

    @PostMapping("/forms/drafts")
    @PreAuthorize("hasAuthority('POST:/api/forms/drafts')")
    public FormSubmitResult upsertDraft(@RequestBody FormDraftRequest request,
                                        @RequestHeader(value = ClientFeatures.HEADER, required = false) String features) {
        FormSubmitResult result = formSubmissionService.upsertDraft(
                SecurityUtils.currentUserId(), request, ActionSource.MOBILE, features);
        return localise(result);
    }

    /** Same authority as saving a draft: only the author of that draft can drop it. */
    @PostMapping("/forms/drafts/discard")
    @PreAuthorize("hasAuthority('POST:/api/forms/drafts')")
    public FormSubmitResult discardDraft(@RequestBody FormDraftDiscardRequest request) {
        FormSubmitResult result = formSubmissionService.discardDraft(
                SecurityUtils.currentUserId(),
                request == null ? null : request.submissionId(),
                request == null ? null : request.localId(),
                request == null ? null : request.expectedUpdatedAt(),
                request == null ? null : request.draftClientActionId(),
                request == null ? null : request.unansweredActionIds());
        return localise(result);
    }

    /** {@code localId} drops a draft whose save landed and whose answer never came back. */
    public record FormDraftDiscardRequest(Long submissionId, String localId, Long expectedUpdatedAt,
                                          String draftClientActionId, List<String> unansweredActionIds) {
    }

    @PostMapping("/forms/submit")
    @PreAuthorize("hasAuthority('POST:/api/forms/submit')")
    public FormSubmitResult submit(@RequestBody FormSubmitRequest request,
                                   @RequestHeader(value = ClientFeatures.HEADER, required = false) String features) {
        FormSubmitResult result = formSubmissionService.submitFinal(
                SecurityUtils.currentUserId(), request, ActionSource.MOBILE, features);
        return localise(result);
    }

    /**
     * The full-history array this path used to stream served tablets older than the changes feed
     * (PWA dc03b07). It had no ceiling and held one connection for its whole length, and every
     * tablet now reads {@code /changes}, so it was removed on 2026-12-17. It answers 410 with
     * {@code CLIENT_UPGRADE_REQUIRED} rather than falling through to the unmapped-path redirect,
     * and touches nothing. The authority {@code GET:/api/form-submissions} stays: {@code /changes}
     * is granted by it.
     */
    @GetMapping("/form-submissions")
    @PreAuthorize("hasAuthority('GET:/api/form-submissions')")
    public ResponseEntity<ApiErrorResponse> fullHistoryRemoved() {
        return ResponseEntity.status(HttpStatus.GONE).body(new ApiErrorResponse(
                ErrorTranslator.toFa(FULL_HISTORY_REMOVED), ClientUpgradeRequiredException.CODE));
    }

    static final String FULL_HISTORY_REMOVED =
            "The full form history is no longer served; update the app, which reads the changes feed.";

    @GetMapping("/form-submissions/changes")
    @PreAuthorize("hasAuthority('GET:/api/form-submissions')")
    public FormHistoryPage changes(@RequestParam(defaultValue = "0") long after,
                                   @RequestParam(required = false) Long through,
                                   @RequestParam(defaultValue = "0") long since,
                                   @RequestParam(defaultValue = "50") int size,
                                   @RequestParam(required = false) String generation) {
        return history.historyPage(SecurityUtils.currentUserId(), after, through, since, size, generation);
    }

    /** Which of the caller's own filings the server still holds; asked after a restored backup (issue R-66). */
    @GetMapping("/form-submissions/held")
    @PreAuthorize("hasAuthority('GET:/api/form-submissions')")
    public java.util.List<FormHistoryPage.Filing> held(@RequestParam java.util.List<Long> ids) {
        return history.held(SecurityUtils.currentUserId(), ids);
    }

    @GetMapping("/form-submissions/{id}")
    @PreAuthorize("hasAuthority('GET:/api/form-submissions/{id}')")
    public FormSubmissionDto getOne(@PathVariable Long id) {
        FormSubmission submission = formAccessService.requireVisible(SecurityUtils.currentUserId(), id);
        return history.copyFor(SecurityUtils.currentUserId(), submission);
    }

    private FormSubmitResult localise(FormSubmitResult result) {
        if (result.getMessage() != null) {
            result.setMessage(ErrorTranslator.toFa(result.getMessage()));
        }
        return result;
    }
}
