package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.ListExportSupport;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.hnp.backendofflinefirst.domain.AssetStatusRequestStatus;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetStatusChangeRequest;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetSearchTerm;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.AssetStatusChangeRequestRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.AssetStatusRequestService;
import com.hnp.backendofflinefirst.service.AssetStatusService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.ui.WebRedirectSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The asset status change queue: file a request, and approve, reject or undo one.
 *
 * <p>Scope is the reporting scope — responsibility through a log sheet — so a supervisor sees
 * the requests for the equipment they are accountable for, the same rule as the asset history
 * page. Deciding is re-checked inside the service; the authority here only gates the page.
 */
@Controller
@RequestMapping("/asset-status-requests")
@RequiredArgsConstructor
public class AssetStatusRequestWebController {

    private static final String LIST_PATH = "/asset-status-requests";

    private final AssetStatusRequestService requestService;
    private final AssetStatusChangeRequestRepository requestRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final AssetAccessService assetAccessService;
    private final LogSheetRepository logSheetRepository;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final UserRepository userRepository;
    private final ListExportSupport exportSupport;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/asset-status-requests')")
    public String list(@RequestParam(required = false) String status,
                       @RequestParam(required = false) Long assetId,
                       @RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        model.addAttribute("activePage", "asset-status-requests");

        AssetStatusRequestStatus statusFilter = parseStatus(status);
        Set<Long> unitIds = assetAccessService.visibleUnitIds();

        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Pageable pageable = WebListSupport.unsortedPageable(page, pageSize);

        // Three cases, and each needs its own answer.
        //
        // `visibleUnitIds()` returns null for an unrestricted admin and an EMPTY set for a user
        // scoped to nothing at all — a distinction that is easy to lose and inverts the result
        // when it is (AGENTS.md). Nothing-at-all is answered without a query, because `IN ()` is
        // not valid SQL.
        //
        // The scoped branch resolves the scope IN THE STATEMENT. It used to materialise the
        // caller's reportable asset ids capped at 5000 and pass them as an `IN` list, which
        // silently dropped every request beyond the cap — see `searchInScope`.
        Page<AssetStatusChangeRequest> result = query(unitIds, statusFilter, assetId, q, pageable);
        long pendingCount;
        if (unitIds == null) {
            pendingCount = requestRepository.countByStatus(AssetStatusRequestStatus.PENDING);
        } else if (unitIds.isEmpty()) {
            pendingCount = 0L;
        } else {
            pendingCount = requestRepository.countByStatusInScope(
                    unitIds, AssetStatusRequestStatus.PENDING.name());
        }

        model.addAttribute("requests", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        model.addAttribute("statusFilter", status != null ? status : "");
        model.addAttribute("selectedAssetId", assetId);
        // Scoped like the list above it. Unscoped, a supervisor restricted to one unit was shown
        // the whole plant's backlog over a list that could never contain it.
        model.addAttribute("pendingCount", pendingCount);

        addLookups(model, result.getContent());
        return "asset-status-requests";
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/asset-status-requests')")
    public String create(@RequestParam Long assetId,
                         @RequestParam(required = false) String requestedStatus,
                         @RequestParam(required = false) String reason,
                         @RequestParam(required = false) String returnTo,
                         RedirectAttributes ra) {
        try {
            requestService.raiseManual(assetId, requestedStatus, reason);
            ra.addFlashAttribute("successMessage", "درخواست تغییر وضعیت ثبت شد.");
        } catch (RuntimeException e) {
            // Translated, never raw: a constraint violation's driver text must not reach the page (B-11).
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return WebRedirectSupport.redirectTo(returnTo, LIST_PATH);
    }

    @PostMapping("/{id}/decide")
    @PreAuthorize("hasAuthority('POST:/asset-status-requests/{id}/decide')")
    public String decide(@PathVariable Long id,
                         @RequestParam String target,
                         @RequestParam(required = false) String note,
                         @RequestParam(required = false) String returnTo,
                         RedirectAttributes ra) {
        try {
            AssetStatusRequestStatus parsed = AssetStatusRequestStatus.valueOf(target);
            requestService.decide(id, parsed, note);
            ra.addFlashAttribute("successMessage", switch (parsed) {
                case APPROVED -> "درخواست تأیید شد و وضعیت دارایی تغییر کرد.";
                case REJECTED -> "درخواست رد شد.";
                case PENDING -> "درخواست به حالت «ثبت شده» بازگشت.";
            });
        } catch (RuntimeException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return WebRedirectSupport.redirectTo(returnTo, LIST_PATH);
    }

    /**
     * Searchable asset picker for the manual request form, scoped to what the user may act on.
     *
     * <p>Uses {@code findReportableAssets} — the same scope {@link AssetStatusRequestService}
     * validates against — so the list can never offer something the save would then refuse.
     * An admin sees everything; a unit-scoped user sees the assets of their operational units
     * and everything below them, exactly as elsewhere in the panel.
     */
    @GetMapping("/options/assets")
    @PreAuthorize("hasAuthority('POST:/asset-status-requests')")
    @ResponseBody
    public List<SelectOptionDto> assetOptions(@RequestParam(required = false) String q,
                                              @RequestParam(defaultValue = "30") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        return assetAccessService.findReportableAssets(q, PageRequest.of(0, safeLimit))
                .getContent().stream()
                .map(a -> SelectOptionDto.of(String.valueOf(a.getId()),
                        a.getAssetCode() + " — " + a.getAssetName()))
                .toList();
    }

    /**
     * The status values this asset's class allows, so the form offers choices rather than a
     * free-text box the operators' own form could never produce.
     *
     * <p>{@code supported=false} means the class declares no status field at all; the form
     * disables submission, and {@code raiseManual} refuses it server-side regardless.
     */
    @GetMapping("/options/statuses")
    @PreAuthorize("hasAuthority('POST:/asset-status-requests')")
    @ResponseBody
    public Map<String, Object> statusOptions(@RequestParam Long assetId) {
        try {
            AssetStatusRequestService.StatusFieldOptions f = requestService.statusOptionsForAsset(assetId);
            AssetEntry asset = assetEntryRepository.findById(assetId).orElse(null);
            return Map.of(
                    "supported", f.supported(),
                    "fieldKey", f.fieldKey() == null ? "" : f.fieldKey(),
                    "options", f.options(),
                    "currentStatus", asset != null && asset.getStatus() != null ? asset.getStatus() : "");
        } catch (RuntimeException e) {
            // Access refused or asset gone: say "not supported" rather than leak which.
            return Map.of("supported", false, "fieldKey", "", "options", List.of(), "currentStatus", "");
        }
    }

    // ── Lookups ──────────────────────────────────────────────────────────────

    /**
     * Names and context resolved in batches rather than per row: a queue page is dominated by a
     * handful of repeat actors and sheets, so per-row lookups would be almost all duplicates.
     */
    /**
     * «خروجی اکسل» (roadmap §67): the page's own query — the reader's units, status, asset and
     * search, in the page's order — up to the export ceiling, reusing {@code GET:/asset-status-requests}.
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/asset-status-requests')")
    public void export(@RequestParam(required = false) String status,
                       @RequestParam(required = false) Long assetId,
                       @RequestParam(required = false) String q,
                       HttpServletResponse response) throws IOException {
        List<AssetStatusChangeRequest> requests = query(assetAccessService.visibleUnitIds(), parseStatus(status),
                assetId, q, exportSupport.unsorted()).getContent();
        Map<Long, AssetEntry> assets = ListExportSupport.byId(
                requests.stream().map(AssetStatusChangeRequest::getAssetId).toList(),
                assetEntryRepository::findAllById, AssetEntry::getId);
        Map<Long, LogSheet> sheets = ListExportSupport.byId(
                requests.stream().map(AssetStatusChangeRequest::getLogSheetId).toList(),
                logSheetRepository::findAllById, LogSheet::getId);
        List<Long> userIds = new java.util.ArrayList<>();
        requests.forEach(r -> {
            userIds.add(r.getRequestedByUserId());
            userIds.add(r.getDecidedByUserId());
        });
        Map<Long, User> users = ListExportSupport.byId(userIds, userRepository::findAllById, User::getId);
        exportSupport.write(response, "asset-status-requests-export.xlsx", "status-requests", new String[]{
                "شناسه", "کد دارایی", "نام دارایی", "وضعیت قبلی", "وضعیت درخواستی", "دلیل", "منبع",
                "شمارهٔ لاگ‌شیت", "فیلد", "درخواست‌دهنده", "ثبت درخواست", "ثبت در دستگاه",
                "وضعیت درخواست", "یادداشت تصمیم", "تصمیم‌گیرنده", "زمان تصمیم"
        }, ListExportSupport.rows(requests, r -> {
            AssetEntry asset = r.getAssetId() == null ? null : assets.get(r.getAssetId());
            LogSheet sheet = r.getLogSheetId() == null ? null : sheets.get(r.getLogSheetId());
            return new Object[]{
                    r.getId(),
                    asset == null ? "#" + r.getAssetId() : asset.getAssetCode(),
                    asset == null ? "" : asset.getAssetName(),
                    blankAsUnset(r.getPreviousStatus()),
                    blankAsUnset(r.getRequestedStatus()),
                    r.getReason(),
                    r.getLogSheetId() == null ? "ثبت دستی"
                            : (sheet != null && sheet.getTemplateName() != null ? sheet.getTemplateName() : "لاگ‌شیت"),
                    r.getLogSheetId(),
                    r.getFieldKey(),
                    r.getRequestedByUserId() == null ? "سیستم" : userName(users.get(r.getRequestedByUserId())),
                    exportSupport.date(r.getRequestedAt()),
                    exportSupport.date(r.getReadingRecordedAt()),
                    statusLabel(r.getStatus()),
                    r.getDecisionNote(),
                    r.getDecidedByUserId() == null ? "" : userName(users.get(r.getDecidedByUserId())),
                    exportSupport.date(r.getDecidedAt())
            };
        }));
    }

    /**
     * The page's query, shared by the list and its file. Three cases, and each needs its own
     * answer: {@code visibleUnitIds()} is null for an unrestricted admin and EMPTY for a user
     * scoped to nothing (AGENTS.md); nothing-at-all is answered without a query, because
     * {@code IN ()} is not valid SQL. The scoped branch resolves the scope in the statement.
     */
    private Page<AssetStatusChangeRequest> query(Set<Long> unitIds, AssetStatusRequestStatus statusFilter,
                                                 Long assetId, String q, Pageable pageable) {
        String like = likeOrNull(q);
        String assetLike = AssetSearchTerm.containing(q);
        if (unitIds == null) {
            return requestRepository.search(statusFilter, assetId, null, like, assetLike, pageable);
        }
        if (unitIds.isEmpty()) {
            return Page.empty(pageable);
        }
        String statusName = statusFilter != null ? statusFilter.name() : null;
        return requestRepository.searchInScope(unitIds, statusName, assetId, like, assetLike, pageable);
    }

    private static String blankAsUnset(String status) {
        return status == null || status.isBlank() ? "ثبت نشده" : status;
    }

    private static String userName(User user) {
        if (user == null) {
            return "";
        }
        return user.getFullName() != null && !user.getFullName().isBlank() ? user.getFullName() : user.getUsername();
    }

    /** As the page's badges read. */
    static String statusLabel(AssetStatusRequestStatus status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case PENDING -> "ثبت شده";
            case APPROVED -> "تأیید شده";
            case REJECTED -> "رد شده";
        };
    }

    /** The requests whose reading no longer says what they ask: it was rejected, replaced or corrected since. */
    private Set<Long> restingOnReplacedReading(List<AssetStatusChangeRequest> requests) {
        List<Long> entryIds = requests.stream().filter(r -> r.getFieldKey() != null)
                .map(AssetStatusChangeRequest::getLogSheetEntryId).filter(Objects::nonNull).distinct().toList();
        if (entryIds.isEmpty()) {
            return Set.of();
        }
        Map<Long, LogSheetEntry> entries = logSheetEntryRepository.findAllById(entryIds).stream()
                .collect(Collectors.toMap(LogSheetEntry::getId, e -> e));
        return requests.stream().filter(r -> r.getFieldKey() != null).filter(r -> {
            LogSheetEntry entry = r.getLogSheetEntryId() == null ? null : entries.get(r.getLogSheetEntryId());
            return entry != null && !Objects.equals(r.getRequestedStatus(), AssetStatusService.normaliseStatus(
                    entry.getFormData() == null ? null : entry.getFormData().get(r.getFieldKey())));
        }).map(AssetStatusChangeRequest::getId).collect(Collectors.toSet());
    }

    private void addLookups(Model model, List<AssetStatusChangeRequest> requests) {
        Set<Long> assetIds = requests.stream().map(AssetStatusChangeRequest::getAssetId)
                .filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<Long> sheetIds = requests.stream().map(AssetStatusChangeRequest::getLogSheetId)
                .filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<Long> userIds = new LinkedHashSet<>();
        requests.forEach(r -> {
            if (r.getRequestedByUserId() != null) userIds.add(r.getRequestedByUserId());
            if (r.getDecidedByUserId() != null) userIds.add(r.getDecidedByUserId());
        });

        Map<Long, AssetEntry> assets = assetIds.isEmpty() ? Map.of()
                : assetEntryRepository.findAllById(assetIds).stream()
                        .collect(Collectors.toMap(AssetEntry::getId, a -> a, (a, b) -> a));
        Map<Long, LogSheet> sheets = sheetIds.isEmpty() ? Map.of()
                : logSheetRepository.findAllById(sheetIds).stream()
                        .collect(Collectors.toMap(LogSheet::getId, s -> s, (a, b) -> a));
        Map<Long, String> users = userIds.isEmpty() ? Map.of()
                : userRepository.findAllById(userIds).stream()
                        .collect(Collectors.toMap(User::getId,
                                u -> u.getFullName() != null && !u.getFullName().isBlank()
                                        ? u.getFullName() : u.getUsername(), (a, b) -> a));

        // Which rows may still be undone, worked out once here so the template can disable the
        // control instead of letting someone click into a refusal.
        Map<Long, Boolean> latest = requests.stream().collect(Collectors.toMap(
                AssetStatusChangeRequest::getId, requestService::isLatestForAsset, (a, b) -> a));

        model.addAttribute("assetById", assets);
        model.addAttribute("sheetById", sheets);
        model.addAttribute("replacedReadingIds", restingOnReplacedReading(requests));
        model.addAttribute("userNameById", users);
        model.addAttribute("isLatestById", latest);
    }

    /**
     * Lower-cased and wrapped in {@code %} once here, so the query compares a column against a
     * literal instead of calling {@code LOWER} on the parameter for every row.
     */
    private static String likeOrNull(String q) {
        String term = WebListSupport.searchTerm(q);
        return term == null ? null : "%" + term.toLowerCase(java.util.Locale.ROOT) + "%";
    }

    private static AssetStatusRequestStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AssetStatusRequestStatus.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
