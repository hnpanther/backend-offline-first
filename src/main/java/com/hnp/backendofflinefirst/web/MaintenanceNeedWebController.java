package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeedEvent;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.domain.Page;
import com.hnp.backendofflinefirst.domain.NeedUnitRole;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import com.hnp.backendofflinefirst.web.support.NeedTimeline;

import java.io.IOException;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * «نیازهای نگهداری» (V58): the needs raised from field-form filings, in the reader's unit scope,
 * and the three decisions on one — start, done, cancel.
 *
 * <p>The detail page reuses {@code GET:/maintenance-needs}: it is the same list narrowed to one row
 * (security.md §4). A refusal redirects with a message, the panel's convention.
 */
@Controller
@RequestMapping("/maintenance-needs")
@RequiredArgsConstructor
public class MaintenanceNeedWebController {

    static final String LIVE = "LIVE";
    static final String ALL = "ALL";

    private final MaintenanceNeedService needService;
    private final com.hnp.backendofflinefirst.service.NeedPhotoService photoService;
    private final com.hnp.backendofflinefirst.service.FormAccessService formAccessService;
    private final OperationalUnitRepository unitRepository;
    private final UserRepository userRepository;
    private final com.hnp.backendofflinefirst.repository.AlarmRepository alarmRepository;
    private final OperationalListExportService exportService;
    private final com.hnp.backendofflinefirst.ui.AssetFilterSupport assetFilterSupport;
    private final com.hnp.backendofflinefirst.ui.FormFilingLabels formFilingLabels;
    private final com.hnp.backendofflinefirst.service.outbound.OutboundRequestService requestService;
    private final com.hnp.backendofflinefirst.web.support.RecordActionPages recordActionPages;

    /**
     * @param state {@code LIVE} (default: open and in progress), a single state, or {@code ALL};
     *              anything else falls back to the default rather than an error page
     */
    @GetMapping
    @PreAuthorize("hasAuthority('GET:/maintenance-needs')")
    public String list(@RequestParam(required = false) String state,
                       @RequestParam(required = false) Long assetId,
                       @RequestParam(required = false) String source,
                       @RequestParam(required = false) String role,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        String stateFilter = normaliseState(state);
        MaintenanceNeedService.Source sourceFilter = MaintenanceNeedService.parseSource(source);
        NeedUnitRole roleFilter = MaintenanceNeedService.parseRole(role);
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Page<AssetMaintenanceNeed> result = needService.findVisible(statesFor(stateFilter), assetId, sourceFilter, roleFilter,
                WebListSupport.unsortedPageable(page, pageSize));
        model.addAttribute("sourceFilter", sourceFilter == null ? "" : sourceFilter.name());
        model.addAttribute("roleFilter", roleFilter == null ? "" : roleFilter.name());
        model.addAttribute("plantWide", !SecurityUtils.isUnitScopedOnly());
        model.addAttribute("openFilings", openFilings(result.getContent()));
        model.addAttribute("activePage", "maintenance-needs");
        model.addAttribute("needs", result.getContent());
        model.addAttribute("stateFilter", stateFilter);
        model.addAttribute("assetFilter", assetId);
        // From the caller's own asset scope (AssetFilterSupport): an asset with no need yet is
        // still named; one the caller may not see shows only its id.
        model.addAttribute("assetFilterName", assetFilterSupport.labelOf(assetId));
        model.addAttribute("openCount", needService.countVisible(MaintenanceNeedState.OPEN));
        model.addAttribute("inProgressCount", needService.countVisible(MaintenanceNeedState.IN_PROGRESS));
        model.addAttribute("states", MaintenanceNeedState.values());
        model.addAttribute("unitById", units(result.getContent()));
        // The source form's title of each row (fragments/reading-source) — one lookup for the page.
        model.addAttribute("formTitleBySubmission", formFilingLabels.titlesBySubmission(
                result.getContent().stream().map(AssetMaintenanceNeed::getFormSubmissionId).toList()));
        // V71: the newest request each row sent to another system — one query for the page.
        model.addAttribute("latestRequestByNeed", requestService.latestForNeeds(
                result.getContent().stream().map(AssetMaintenanceNeed::getId).toList()));
        WebListSupport.addPagination(model, result, null, page, pageSize);
        return "maintenance-needs";
    }

    /**
     * The list as an Excel file: the same {@code state} and {@code assetId}, scope and order as the
     * page. Reuses {@code GET:/maintenance-needs} (security.md §4).
     */
    /**
     * The asset picker of the filter: assets the caller may see, by code or name. Reuses
     * {@code GET:/maintenance-needs} (security.md §4): it serves only this page's filter.
     */
    @GetMapping("/options/assets")
    @PreAuthorize("hasAuthority('GET:/maintenance-needs')")
    @org.springframework.web.bind.annotation.ResponseBody
    public List<com.hnp.backendofflinefirst.dto.SelectOptionDto> assetOptions(
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "30") int limit) {
        return assetFilterSupport.options(q, limit);
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/maintenance-needs')")
    public void export(@RequestParam(required = false) String state,
                       @RequestParam(required = false) Long assetId,
                       @RequestParam(required = false) String source,
                       @RequestParam(required = false) String role,
                       HttpServletResponse response) throws IOException {
        exportService.exportNeeds(statesFor(normaliseState(state)), assetId,
                MaintenanceNeedService.parseSource(source), MaintenanceNeedService.parseRole(role), response);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('GET:/maintenance-needs')")
    public String detail(@PathVariable Long id, Model model, RedirectAttributes ra) {
        AssetMaintenanceNeed need;
        try {
            need = needService.requireVisible(id);
        } catch (IllegalArgumentException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/maintenance-needs";
        }
        List<AssetMaintenanceNeedEvent> events = needService.timeline(id);
        model.addAttribute("activePage", "maintenance-needs");
        model.addAttribute("need", need);
        List<AssetMaintenanceNeed> similar = needService.similarOpen(need);
        model.addAttribute("similarNeeds", similar);
        model.addAttribute("owned", needService.isOwned(need));
        model.addAttribute("photos", photoService.photos(need));
        model.addAttribute("openFilings", openFilings(List.of(need)));
        model.addAttribute("unitById", units(java.util.stream.Stream.concat(java.util.stream.Stream.of(need), similar.stream()).toList()));
        model.addAttribute("sourceReadingWithdrawn", need.getAlarmId() != null && alarmRepository.findById(need.getAlarmId())
                .filter(alarm -> alarm.getCloseReason() == com.hnp.backendofflinefirst.domain.AlarmCloseReason.EVIDENCE_WITHDRAWN)
                .isPresent());
        Map<Long, String> formTitles = formFilingLabels.titlesBySubmission(
                java.util.Collections.singletonList(need.getFormSubmissionId()));
        model.addAttribute("formTitleBySubmission", formTitles);
        Set<Long> userIds = new HashSet<>();
        events.forEach(event -> addIfPresent(userIds, event.getActorUserId()));
        addIfPresent(userIds, need.getRaisedByUserId());
        Map<Long, String> userNames = new HashMap<>();
        for (User user : userRepository.findAllById(userIds)) {
            userNames.put(user.getId(), user.getFullName() != null && !user.getFullName().isBlank()
                    ? user.getFullName() : user.getUsername());
        }
        // V71: the buttons this need offers (only to whoever may press them) and every request sent.
        recordActionPages.addTo(model, OutboundSubjectType.MAINTENANCE_NEED, id);
        model.addAttribute("userNames", userNames);
        String formTitle = need.getFormSubmissionId() == null ? null : formTitles.get(need.getFormSubmissionId());
        model.addAttribute("timeline", NeedTimeline.of(events, need.getAlarmId() != null ? "از آلارم #" + need.getAlarmId()
                : "از فرم " + (formTitle == null ? "" : "«" + formTitle + "» ") + "#" + need.getFormSubmissionId(), userNames));
        return "maintenance-need-detail";
    }

    /** One picture of the filing that raised the need, through the need (V92). */
    @GetMapping("/{id}/photos/{fileId}")
    @PreAuthorize("hasAuthority('GET:/maintenance-needs/{id}/photos/{fileId}')")
    public ResponseEntity<Resource> photo(@PathVariable Long id, @PathVariable String fileId) throws IOException {
        var file = photoService.open(id, fileId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.attachment().getMimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(file.attachment().getId()).build().toString())
                // Its reader may lose the need, or the filing may be withdrawn: asked for each time.
                .cacheControl(CacheControl.noStore()).body(file.content());
    }

    @PostMapping("/{id}/transition")
    @PreAuthorize("hasAuthority('POST:/maintenance-needs/{id}/transition')")
    public String transition(@PathVariable Long id,
                             @RequestParam(required = false) String action,
                             @RequestParam(required = false) String note,
                             RedirectAttributes ra) {
        try {
            MaintenanceNeedService.Action parsed = MaintenanceNeedService.parseAction(action);
            AssetMaintenanceNeed saved = needService.transition(id, parsed, note, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "وضعیت نیاز نگهداری «" + saved.getState().labelFa() + "» شد.");
        } catch (PessimisticLockingFailureException e) {
            ra.addFlashAttribute("errorMessage", "این نیاز همین حالا در حال تغییر است؛ دوباره تلاش کنید.");
        } catch (IllegalArgumentException | IllegalStateException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/maintenance-needs/" + id;
    }

    /**
     * Presses a button: a request to another system (V71). The questions arrive as
     * {@code answer_<key>}; everything is checked again by the service.
     */
    @PostMapping("/{id}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/maintenance-needs/{id}/actions/{actionId}')")
    public String pressAction(@PathVariable Long id, @PathVariable Long actionId,
                              jakarta.servlet.http.HttpServletRequest request, RedirectAttributes ra) {
        recordActionPages.press(OutboundSubjectType.MAINTENANCE_NEED, id, actionId, request, ra);
        return "redirect:/maintenance-needs/" + id;
    }

    /**
     * Sends a failed or rejected request again from the need's own page — the press authority:
     * it is the same decision taken again (security.md §4). The same id and body go out.
     */
    @PostMapping("/{id}/requests/{requestId}/resend")
    @PreAuthorize("hasAuthority('POST:/maintenance-needs/{id}/actions/{actionId}')")
    public String resendRequest(@PathVariable Long id, @PathVariable String requestId, RedirectAttributes ra) {
        recordActionPages.resend(OutboundSubjectType.MAINTENANCE_NEED, id, requestId, ra);
        return "redirect:/maintenance-needs/" + id;
    }

    static String normaliseState(String raw) {
        if (raw == null || raw.isBlank()) {
            return LIVE;
        }
        String upper = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (LIVE.equals(upper) || ALL.equals(upper)) {
            return upper;
        }
        return MaintenanceNeedState.parse(upper) == null ? LIVE : upper;
    }

    static Collection<MaintenanceNeedState> statesFor(String filter) {
        if (ALL.equals(filter)) {
            return null;
        }
        if (LIVE.equals(filter)) {
            return List.of(MaintenanceNeedState.OPEN, MaintenanceNeedState.IN_PROGRESS);
        }
        return List.of(MaintenanceNeedState.parse(filter));
    }

    private Set<Long> openFilings(List<AssetMaintenanceNeed> needs) {
        return formAccessService.visibleAmong(SecurityUtils.currentUserId(), needs.stream().map(AssetMaintenanceNeed::getFormSubmissionId).toList());
    }

    private Map<Long, OperationalUnit> units(List<AssetMaintenanceNeed> needs) {
        Set<Long> ids = new HashSet<>();
        needs.forEach(need -> ids.addAll(need.getUnits().keySet()));
        Map<Long, OperationalUnit> byId = new HashMap<>();
        if (!ids.isEmpty()) {
            unitRepository.findAllById(ids).forEach(unit -> byId.put(unit.getId(), unit));
        }
        return byId;
    }

    private static void addIfPresent(Set<Long> ids, Long id) {
        if (id != null) {
            ids.add(id);
        }
    }
}
