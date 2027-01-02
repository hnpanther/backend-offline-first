package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.dto.LogSheetAssignRequest;
import com.hnp.backendofflinefirst.dto.LogSheetBatchRequest;
import com.hnp.backendofflinefirst.dto.LogSheetBundleDto;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.dto.LogSheetProgressRequest;
import com.hnp.backendofflinefirst.dto.LogSheetProgressResult;
import com.hnp.backendofflinefirst.dto.LogSheetInboxResponse;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.mapper.LogSheetEntryMapper;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.AssetCardService;
import com.hnp.backendofflinefirst.service.TabletVisibility;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.LogSheetFieldService;
import com.hnp.backendofflinefirst.service.InboxBundleVersions;
import com.hnp.backendofflinefirst.service.LogSheetAccessService;
import com.hnp.backendofflinefirst.service.LogSheetAssignmentService;
import com.hnp.backendofflinefirst.service.LogSheetBundleService;
import com.hnp.backendofflinefirst.service.LogSheetService;
import com.hnp.backendofflinefirst.ui.ApiResponseSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Mobile-facing log-sheet API for the offline-first operator app: pull the inbox,
 * claim/release work while online, and sync completed sheets in batch.
 */
@RestController
@RequestMapping("/api/log-sheets")
@RequiredArgsConstructor
public class LogSheetController {

    private final LogSheetService logSheetService;
    private final LogSheetAccessService logSheetAccessService;
    private final LogSheetAssignmentService assignmentService;
    private final LogSheetBundleService bundleService;
    private final InboxBundleVersions bundleVersions;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final LogSheetRepository logSheetRepository;
    private final AssetCardService assetCardService;
    private final TabletVisibility tabletVisibility;
    private final LogSheetFieldService sheetFieldService;
    private final AssetFieldQueryService assetFieldQueryService;
    private final AssetAccessService assetAccessService;

    @GetMapping("/inbox")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/inbox')")
    public LogSheetInboxResponse inbox(@RequestHeader(name = "X-Entry-Schema", required = false) String schemaVersion,
                                       @RequestHeader(name = com.hnp.backendofflinefirst.domain.ClientFeatures.HEADER, required = false) String clientFeatures,
                                       @RequestHeader(name = InboxBundleVersions.HEADER, required = false) String heldBundles) {
        Long userId = SecurityUtils.currentUserId();
        java.util.Map<Long, String> held = InboxBundleVersions.parse(heldBundles);
        List<LogSheetBundleDto> assigned = logSheetAccessService.findAssignedTo(userId).stream()
                // An app that names no schema version cannot be told «needs a newer app» either: it would store an empty round.
                .filter(sheet -> schemaVersion != null || compatible(sheet, null))
                .map(sheet -> bundleService.buildForInbox(sheet, clientFeatures, compatible(sheet, schemaVersion)))
                .map(bundle -> heldBundles == null || bundle.getUpgradeRequired() != null ? bundle : bundleVersions.withoutWhatIsHeld(bundle, held))
                .toList();
        return new LogSheetInboxResponse(
                System.currentTimeMillis(),
                assigned,
                logSheetAccessService.findAvailablePool(userId).stream().filter(s -> compatible(s, schemaVersion)).toList(),
                logSheetAccessService.findTeamOpenForSupervisor(userId).stream().filter(s -> compatible(s, schemaVersion)).toList(),
                logSheetRepository.databaseLife());
    }

    /** Full offline bundle for a single log sheet (metadata + entries + scoped context). */
    @GetMapping("/{id}/bundle")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/{id}/bundle')")
    public LogSheetBundleDto bundle(@PathVariable Long id,
                                    @RequestHeader(name = "X-Entry-Schema", required = false) String schemaVersion,
                                    @RequestHeader(name = com.hnp.backendofflinefirst.domain.ClientFeatures.HEADER, required = false) String clientFeatures) {
        return withDatabaseLife(bundleService.buildFullBundle(requireCompatible(id, schemaVersion), clientFeatures));
    }

    /**
     * Older accepted rounds of one asset of this round — the asset card's «more history» (V57),
     * online only. Reuses the bundle's authority: the bundle already carries the newest of these
     * rounds, and this is more of the same, for the same round. Refused unless the round is
     * visible to the caller and names this asset, so it cannot page through any asset's history;
     * refused as well while the tablet does not show history (V83).
     *
     * <p>{@code source} (2026-12-13): {@code round} — the default, and all a tablet before it
     * asks — {@code form} or {@code all}. Accepted form filings are the asset's readings exactly as
     * the card's {@code recentFilings} carries them; an unknown value reads rounds.
     */
    @GetMapping("/{id}/assets/{assetId}/history")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/{id}/bundle')")
    public ResponseEntity<AssetCardDto.HistoryPage> assetHistory(@PathVariable Long id,
                                                                @PathVariable Long assetId,
                                                                @RequestParam(required = false) Long beforeAt,
                                                                @RequestParam(required = false) Long beforeSheetId,
                                                                @RequestParam(required = false) Long beforeFilingId,
                                                                @RequestParam(required = false) String source,
                                                                @RequestParam(required = false) Integer limit) {
        tabletVisibility.requireAssetHistory();
        LogSheet sheet = logSheetAccessService.requireVisibleLogSheet(id);
        if (!logSheetEntryRepository.existsByLogSheetIdAndAssetId(sheet.getId(), assetId)) {
            throw new org.springframework.security.access.AccessDeniedException("Asset is not part of this round.");
        }
        return ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(assetCardService.history(assetId, sheet.getId(), beforeAt, beforeSheetId, beforeFilingId,
                        com.hnp.backendofflinefirst.domain.ReadingSource.parse(
                                source, com.hnp.backendofflinefirst.domain.ReadingSource.ROUND),
                        limit));
    }

    /**
     * Equipment search for one asset question of this round. Reuses the bundle authority.
     * A blank query returns nothing: this is a search, not a directory download.
     */
    @GetMapping("/{id}/fields/{key}/assets")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/{id}/bundle')")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public java.util.List<AssetFieldQueryService.AssetHit> questionAssets(@PathVariable Long id,
                                                                          @PathVariable String key,
                                                                          @RequestParam(required = false) String q,
                                                                          @RequestParam(required = false) Integer limit) {
        LogSheet sheet = logSheetAccessService.requireVisibleLogSheet(id);
        var field = sheetFieldService.resolveForSheet(sheet).stream()
                .filter(item -> key.equals(item.getKey()) && AssetValues.isAssetField(item.getDataType()))
                .findFirst()
                .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException(
                        "Question is not an asset field."));
        if (q == null || q.isBlank()) {
            return java.util.List.of();
        }
        return assetFieldQueryService.search(field.getDataType(), field.getValidation(),
                assetAccessService.visibleUnitIds(), q,
                limit == null ? AssetFieldQueryService.SEARCH_LIMIT : limit);
    }

    /** Authoritative asset rows for a log sheet (generated on the server at sheet creation). */
    @GetMapping("/{id}/entries")
    @PreAuthorize("hasAuthority('GET:/api/log-sheets/inbox')")
    public List<LogSheetEntryDto> entries(@PathVariable Long id, @RequestHeader(name = "X-Entry-Schema", required = false) String schemaVersion) {
        requireCompatible(id, schemaVersion);
        return logSheetEntryRepository.findByLogSheetId(id).stream()
                .map(LogSheetEntryMapper::toDto)
                .toList();
    }

    @PostMapping("/{id}/claim")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/{id}/claim')")
    public LogSheetBundleDto claim(@PathVariable Long id,
                                   @RequestHeader(name = "X-Entry-Schema", required = false) String schemaVersion,
                                   @RequestHeader(name = com.hnp.backendofflinefirst.domain.ClientFeatures.HEADER, required = false) String clientFeatures) {
        requireCompatible(id, schemaVersion);
        LogSheet visible = logSheetAccessService.requireVisibleLogSheet(id);
        bundleService.requireLayoutClient(visible, clientFeatures);
        LogSheet sheet = assignmentService.claim(id, SecurityUtils.currentUserId(), ActionSource.MOBILE);
        return withDatabaseLife(bundleService.buildFullBundle(sheet, clientFeatures));
    }

    private LogSheetBundleDto withDatabaseLife(LogSheetBundleDto bundle) {
        bundle.setDatabaseLife(logSheetRepository.databaseLife());
        return bundle;
    }

    @PostMapping("/{id}/release")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/{id}/release')")
    public LogSheet release(@PathVariable Long id) {
        return assignmentService.release(id, SecurityUtils.currentUserId(), ActionSource.MOBILE);
    }

    @PostMapping("/{id}/assign")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/{id}/assign')")
    public LogSheet assign(@PathVariable Long id, @RequestBody LogSheetAssignRequest body, @RequestHeader(name = "X-Entry-Schema", required = false) String schemaVersion) {
        if (body == null || body.getOperatorId() == null) {
            throw new IllegalArgumentException("operatorId is required.");
        }
        requireCompatible(id, schemaVersion);
        return assignmentService.assign(
                id, body.getOperatorId(), SecurityUtils.currentUserId(), ActionSource.MOBILE);
    }

    @PostMapping("/{id}/reassign")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/{id}/reassign')")
    public LogSheet reassign(@PathVariable Long id, @RequestBody LogSheetAssignRequest body, @RequestHeader(name = "X-Entry-Schema", required = false) String schemaVersion) {
        if (body == null || body.getOperatorId() == null) {
            throw new IllegalArgumentException("operatorId is required.");
        }
        requireCompatible(id, schemaVersion);
        return assignmentService.reassign(
                id, body.getOperatorId(), SecurityUtils.currentUserId(), ActionSource.MOBILE);
    }

    private LogSheet requireCompatible(Long id, String version) {
        LogSheet sheet = logSheetAccessService.requireVisibleLogSheet(id);
        if (!compatible(sheet, version)) throw new IllegalStateException("Update the app to open this parameter round.");
        return sheet;
    }

    private static boolean compatible(LogSheet sheet, String version) {
        return sheet.getEntrySchema() == null || !sheet.getEntrySchema().filtered() || "1".equals(version);
    }

    @PostMapping("/batch")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/batch')")
    public ResponseEntity<List<LogSheetSubmitResult>> submitBatch(
            @RequestBody LogSheetBatchRequest request,
            @RequestParam(defaultValue = "false") boolean itemRetry) {
        var results = logSheetService.submitBatch(request.getLogSheets());
        // Older tablets understand HTTP 503 and can safely replay already committed items.
        if (!itemRetry && results.stream().anyMatch(item -> "RETRY_LATER".equals(item.getOutcome()))) {
            return ResponseEntity.status(503).build();
        }
        return ResponseEntity.ok(ApiResponseSupport.localizeLogSheetSubmitResults(results));
    }

    /**
     * Partial values from rounds still being walked, so a supervisor can see how far one has got.
     *
     * <p><b>Its own endpoint, not a mode of {@code /batch}.</b> The two answer different
     * questions — one delivers finished work, the other publishes unfinished work — and their
     * outcome vocabularies are different because the device has to act on them differently. A
     * refused progress push must never touch a row's local {@code status} or {@code syncStatus};
     * those belong to the submit path, and sharing one response type is how a "the server said
     * no" branch ends up marking real, undelivered work as failed.
     *
     * <p>Its own permission for the same reason: a site can stop the live-progress traffic
     * without stopping anybody delivering a round.
     */
    @PostMapping("/progress")
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/progress')")
    public List<LogSheetProgressResult> saveProgress(@RequestBody LogSheetProgressRequest request) {
        return ApiResponseSupport.localizeLogSheetProgressResults(
                logSheetService.saveProgressBatch(request == null ? null : request.getLogSheets()));
    }
}
