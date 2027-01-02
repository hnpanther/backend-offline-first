package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import com.hnp.backendofflinefirst.entity.AssetConditionEvent;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.AssetConditionService;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import com.hnp.backendofflinefirst.service.OperationalListExportService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * «وضعیت سلامت تجهیزات» (V58): how many assets the viewer may see stand in each condition, the
 * ones that are not NORMAL, and an engineer's review of one asset.
 *
 * <p>The per-asset page reuses {@code GET:/asset-conditions}: it is the dashboard narrowed to one
 * asset (security.md §4). It answers only for an asset the viewer may see.
 */
@Controller
@RequestMapping("/asset-conditions")
@RequiredArgsConstructor
public class AssetConditionWebController {

    private static final int HISTORY_LIMIT = 50;

    private final com.hnp.backendofflinefirst.web.support.RecordActionPages recordActionPages;
    private final AssetConditionService conditionService;
    private final MaintenanceNeedService needService;
    private final AssetAccessService assetAccessService;
    private final AssetEntryRepository assetEntryRepository;
    private final UserRepository userRepository;
    private final OperationalListExportService exportService;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/asset-conditions')")
    public String dashboard(@RequestParam(required = false) String state,
                            @RequestParam(required = false) String q,
                            @RequestParam(defaultValue = "0") int page,
                            @RequestParam(required = false) Integer size,
                            Model model) {
        AssetConditionState filter = AssetConditionState.parse(state);
        if (filter == AssetConditionState.NORMAL) {
            filter = null; // NORMAL is the remainder; listing 200,000 healthy pumps helps nobody
        }
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        String term = WebListSupport.searchTerm(q);
        AssetConditionService.Dashboard dashboard = conditionService.dashboard(filter, term, page, pageSize);
        var pageable = PageRequest.of(Math.max(page, 0), Math.clamp(pageSize, 1, 100));
        var result = new PageImpl<>(dashboard.rows(), pageable, dashboard.rowCount());
        model.addAttribute("activePage", "asset-conditions");
        model.addAttribute("counts", dashboard.counts());
        model.addAttribute("totalAssets", dashboard.totalAssets());
        model.addAttribute("rows", dashboard.rows());
        model.addAttribute("stateFilter", filter == null ? "" : filter.name());
        model.addAttribute("states", AssetConditionState.values());
        model.addAttribute("assetById", assets(dashboard.rows().stream().map(AssetCondition::getAssetId).toList()));
        model.addAttribute("listedStates", java.util.Arrays.stream(AssetConditionState.values())
                .filter(s -> s != AssetConditionState.NORMAL).toList());
        model.addAttribute("activeFilterCount", filter == null ? 0 : 1);
        WebListSupport.addPagination(model, result, term, page, pageSize);
        return "asset-conditions";
    }

    /**
     * The dashboard's list as an Excel file: the same {@code state} filter (NORMAL is never
     * listed), scope and order. Reuses {@code GET:/asset-conditions} (security.md §4).
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/asset-conditions')")
    public void export(@RequestParam(required = false) String state,
                       @RequestParam(required = false) String q,
                       HttpServletResponse response) throws IOException {
        AssetConditionState filter = AssetConditionState.parse(state);
        exportService.exportConditions(filter == AssetConditionState.NORMAL ? null : filter,
                WebListSupport.searchTerm(q), response);
    }

    @GetMapping("/{assetId}")
    @PreAuthorize("hasAuthority('GET:/asset-conditions')")
    public String detail(@PathVariable Long assetId, Model model, RedirectAttributes ra) {
        AssetEntry asset;
        try {
            asset = assetAccessService.requireVisible(assetId);
        } catch (IllegalArgumentException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/asset-conditions";
        }
        AssetCondition condition = conditionService.conditionsFor(List.of(assetId)).get(assetId);
        List<AssetConditionEvent> history = conditionService.history(assetId, HISTORY_LIMIT);
        model.addAttribute("activePage", "asset-conditions");
        model.addAttribute("asset", asset);
        model.addAttribute("condition", condition);
        model.addAttribute("effective", condition == null ? AssetConditionState.NORMAL : condition.getEffectiveState());
        model.addAttribute("history", history);
        model.addAttribute("reviewStates", AssetConditionState.values());
        var needs = needService.liveForAssets(List.of(assetId)).getOrDefault(assetId, List.of());
        model.addAttribute("liveNeeds", needs);
        // Another unit's need is named here, and not a link to a refusal.
        model.addAttribute("openNeeds", needService.idsInScope(needs));
        Set<Long> userIds = new HashSet<>();
        history.forEach(event -> {
            if (event.getActorUserId() != null) {
                userIds.add(event.getActorUserId());
            }
        });
        if (condition != null && condition.getReviewedByUserId() != null) {
            userIds.add(condition.getReviewedByUserId());
        }
        Map<Long, String> userNames = new HashMap<>();
        for (User user : userRepository.findAllById(userIds)) {
            userNames.put(user.getId(), user.getFullName() != null && !user.getFullName().isBlank()
                    ? user.getFullName() : user.getUsername());
        }
        model.addAttribute("userNames", userNames);
        recordActionPages.addTo(model, com.hnp.backendofflinefirst.domain.OutboundSubjectType.ASSET, assetId);
        return "asset-condition-detail";
    }

    /** {@code state} blank or {@code CLEAR} removes the review and returns the asset to the suggestion. */
    @PostMapping("/{assetId}/review")
    @PreAuthorize("hasAuthority('POST:/asset-conditions/{assetId}/review')")
    public String review(@PathVariable Long assetId,
                         @RequestParam(required = false) String state,
                         @RequestParam(required = false) String note,
                         RedirectAttributes ra) {
        try {
            AssetConditionState parsed = AssetConditionState.parse(state);
            boolean clearing = state == null || state.isBlank() || "CLEAR".equalsIgnoreCase(state.trim());
            if (parsed == null && !clearing) {
                throw new IllegalArgumentException("وضعیت انتخاب‌شده معتبر نیست.");
            }
            AssetCondition saved = conditionService.review(assetId, parsed, note, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "وضعیت تجهیز «" + saved.getEffectiveState().labelFa() + "» ثبت شد.");
        } catch (IllegalArgumentException | IllegalStateException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/asset-conditions/" + assetId;
    }

    private Map<Long, AssetEntry> assets(List<Long> ids) {
        Map<Long, AssetEntry> byId = new HashMap<>();
        if (!ids.isEmpty()) {
            assetEntryRepository.findAllById(ids).forEach(asset -> byId.put(asset.getId(), asset));
        }
        return byId;
    }
}
