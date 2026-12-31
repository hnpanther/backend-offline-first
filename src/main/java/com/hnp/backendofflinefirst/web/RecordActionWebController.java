package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.service.LogSheetAccessService;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.web.support.RecordActionPages;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

/**
 * Buttons to other systems on a filing, a round, one asset of a round and an asset (V89): one press
 * and one «send again» for each, all through {@link RecordActionPages}. A maintenance need keeps its
 * own addresses in {@link MaintenanceNeedWebController}.
 *
 * <p>A press has a permission of its own per kind of record; sending the same request again is the
 * same decision, so it has the same one (security.md §4).
 */
@Controller
@RequiredArgsConstructor
public class RecordActionWebController {

    private final RecordActionPages pages;
    private final LogSheetAccessService logSheetAccessService;
    private final LogSheetEntryRepository entryRepository;
    private final AssetEntryRepository assetRepository;

    @PostMapping("/form-submissions/{id}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/form-submissions/{id}/actions/{actionId}')")
    public String pressOnFiling(@PathVariable Long id, @PathVariable Long actionId, HttpServletRequest request, RedirectAttributes ra) {
        pages.press(OutboundSubjectType.FORM_SUBMISSION, id, actionId, request, ra);
        return "redirect:/form-submissions/" + id + "#requests";
    }

    @PostMapping("/form-submissions/{id}/requests/{requestId}/resend")
    @PreAuthorize("hasAuthority('POST:/form-submissions/{id}/actions/{actionId}')")
    public String resendOnFiling(@PathVariable Long id, @PathVariable String requestId, RedirectAttributes ra) {
        pages.resend(OutboundSubjectType.FORM_SUBMISSION, id, requestId, ra);
        return "redirect:/form-submissions/" + id + "#requests";
    }

    @PostMapping("/log-sheets/{id}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/log-sheets/{id}/actions/{actionId}')")
    public String pressOnRound(@PathVariable Long id, @PathVariable Long actionId, HttpServletRequest request, RedirectAttributes ra) {
        pages.press(OutboundSubjectType.LOG_SHEET, id, actionId, request, ra);
        return "redirect:/log-sheets/" + id + "#requests";
    }

    @PostMapping("/log-sheets/{id}/requests/{requestId}/resend")
    @PreAuthorize("hasAuthority('POST:/log-sheets/{id}/actions/{actionId}')")
    public String resendOnRound(@PathVariable Long id, @PathVariable String requestId, RedirectAttributes ra) {
        pages.resend(OutboundSubjectType.LOG_SHEET, id, requestId, ra);
        return "redirect:/log-sheets/" + id + "#requests";
    }

    /** One asset of a round has a page of its own for its buttons: a round holds up to hundreds of assets. */
    @GetMapping("/log-sheets/{id}/entries/{entryId}/actions")
    @PreAuthorize("hasAuthority('GET:/log-sheets/{id}/entries/{entryId}/actions')")
    public String roundAsset(@PathVariable Long id, @PathVariable Long entryId, Model model) {
        LogSheet sheet = logSheetAccessService.requireVisibleLogSheet(id);
        model.addAttribute("activePage", "log-sheets");
        model.addAttribute("logSheet", sheet);
        LogSheetEntry entry = entry(id, entryId);
        model.addAttribute("entry", entry);
        model.addAttribute("assetCodeById", entry.getAssetId() == null ? Map.of()
                : assetRepository.findById(entry.getAssetId()).filter(a -> a.getAssetCode() != null)
                        .map(a -> Map.of(a.getId(), a.getAssetCode())).orElse(Map.of()));
        pages.addTo(model, OutboundSubjectType.LOG_SHEET_ASSET, entryId);
        return "log-sheet-entry-actions";
    }

    @PostMapping("/log-sheets/{id}/entries/{entryId}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/log-sheets/{id}/entries/{entryId}/actions/{actionId}')")
    public String pressOnRoundAsset(@PathVariable Long id, @PathVariable Long entryId, @PathVariable Long actionId,
                                    HttpServletRequest request, RedirectAttributes ra) {
        entry(id, entryId);
        pages.press(OutboundSubjectType.LOG_SHEET_ASSET, entryId, actionId, request, ra);
        return "redirect:/log-sheets/" + id + "/entries/" + entryId + "/actions";
    }

    @PostMapping("/log-sheets/{id}/entries/{entryId}/requests/{requestId}/resend")
    @PreAuthorize("hasAuthority('POST:/log-sheets/{id}/entries/{entryId}/actions/{actionId}')")
    public String resendOnRoundAsset(@PathVariable Long id, @PathVariable Long entryId, @PathVariable String requestId,
                                     RedirectAttributes ra) {
        entry(id, entryId);
        pages.resend(OutboundSubjectType.LOG_SHEET_ASSET, entryId, requestId, ra);
        return "redirect:/log-sheets/" + id + "/entries/" + entryId + "/actions";
    }

    @PostMapping("/asset-conditions/{assetId}/actions/{actionId}")
    @PreAuthorize("hasAuthority('POST:/asset-conditions/{assetId}/actions/{actionId}')")
    public String pressOnAsset(@PathVariable Long assetId, @PathVariable Long actionId, HttpServletRequest request, RedirectAttributes ra) {
        pages.press(OutboundSubjectType.ASSET, assetId, actionId, request, ra);
        return "redirect:/asset-conditions/" + assetId + "#requests";
    }

    @PostMapping("/asset-conditions/{assetId}/requests/{requestId}/resend")
    @PreAuthorize("hasAuthority('POST:/asset-conditions/{assetId}/actions/{actionId}')")
    public String resendOnAsset(@PathVariable Long assetId, @PathVariable String requestId, RedirectAttributes ra) {
        pages.resend(OutboundSubjectType.ASSET, assetId, requestId, ra);
        return "redirect:/asset-conditions/" + assetId + "#requests";
    }

    /** The entry of this round: an entry id of another round is not a way into it. */
    private LogSheetEntry entry(Long sheetId, Long entryId) {
        return entryRepository.findByIdAndLogSheetId(entryId, sheetId)
                .orElseThrow(() -> new IllegalArgumentException(FaMessages.logSheetEntryNotFound()));
    }
}
