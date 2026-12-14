package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.hnp.backendofflinefirst.domain.IntegrationFormScope;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.ApiKey;
import com.hnp.backendofflinefirst.entity.LogSheetCategory;
import com.hnp.backendofflinefirst.repository.ApiKeyUsageRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.ApiKeyScopeService;
import com.hnp.backendofflinefirst.service.ApiKeyService;
import com.hnp.backendofflinefirst.service.LogSheetCategoryService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Admin page for third-party integration keys: issue, pause, revoke, and read the usage log.
 *
 * <p><b>The created key is passed as a flash attribute and then gone.</b> It is not stored, not
 * re-rendered on a refresh, and not recoverable from any page — which is the whole point of
 * storing only its hash. The page says so plainly, because an administrator who assumes they
 * can come back for it later will close the dialog and then need a new key issued.
 */
@Controller
@RequestMapping("/integration-keys")
@RequiredArgsConstructor
public class IntegrationKeyWebController {

    /** Usage rows shown beneath the key list. Enough to see today's traffic, not a report. */
    private static final int USAGE_PAGE_SIZE = 50;

    private final ApiKeyService apiKeyService;
    private final ApiKeyScopeService apiKeyScopeService;
    private final LogSheetCategoryService categoryService;
    private final ApiKeyUsageRepository apiKeyUsageRepository;
    private final DateUtils dateUtils;
    private final ListExportSupport exportSupport;
    private final FormDefinitionService formDefinitionService;

    /** A status a key's scope can name, in the order a round reaches it. */
    public record StatusOption(String name, String label) {}

    /**
     * The scope statuses, in a fixed order, with the labels the log-sheet list uses for them —
     * so «تأییدشده» means the same thing on both pages.
     */
    static final List<StatusOption> SCOPE_STATUSES = List.of(
            new StatusOption(LogSheetStatus.SUBMITTED.name(), "تکمیل‌شده"),
            new StatusOption(LogSheetStatus.APPROVED.name(), "تأییدشده"),
            new StatusOption(LogSheetStatus.VOIDED.name(), "ابطال‌شده"),
            new StatusOption(LogSheetStatus.EXPIRED.name(), "منقضی"),
            new StatusOption(LogSheetStatus.CANCELLED.name(), "لغو‌شده"));

    /**
     * How one key's scope reads on the page.
     *
     * @param categoryIds space-separated, for the edit dialog to tick
     * @param statuses    space-separated names, for the edit dialog to tick
     */
    public record ScopeView(boolean unrestricted, List<String> categoryNames, List<String> statusLabels,
                            String categoryIds, String statuses) {

        static ScopeView of(IntegrationKeyScope scope, Map<Long, LogSheetCategory> categories) {
            List<String> categoryNames = scope.categoryIds() == null ? List.of()
                    : scope.categoryIds().stream().sorted()
                        .map(id -> categories.containsKey(id) ? categories.get(id).getName() : "#" + id)
                        .toList();
            List<String> statusLabels = scope.statuses() == null ? List.of()
                    : SCOPE_STATUSES.stream()
                        .filter(o -> scope.statuses().contains(LogSheetStatus.valueOf(o.name())))
                        .map(StatusOption::label).toList();
            return new ScopeView(scope.isUnrestricted(), categoryNames, statusLabels,
                    scope.categoryIds() == null ? "" : scope.categoryIds().stream().sorted()
                            .map(String::valueOf).collect(Collectors.joining(" ")),
                    scope.statusesColumn() == null ? "" : scope.statusesColumn().replace(',', ' '));
        }
    }

    /**
     * How one key's form scope (V68) reads on the page.
     *
     * @param mode      NONE, ALL or SELECTED — what the dialog's radio starts on
     * @param summary   the one line the list shows
     * @param formNames the titles of a SELECTED key's forms
     * @param formIds   space-separated, for the edit dialog to tick
     */
    public record FormScopeView(String mode, String summary, List<String> formNames, String formIds) {

        static FormScopeView of(IntegrationFormScope scope, Map<Long, FormDefinition> forms) {
            List<String> names = scope.formIds().stream().sorted()
                    .map(id -> forms.containsKey(id) ? forms.get(id).getTitle() : "#" + id)
                    .toList();
            String summary = switch (scope.mode()) {
                case NONE -> "بدون دسترسی به فرم‌ها";
                case ALL -> "همه فرم‌ها";
                case SELECTED -> names.isEmpty() ? "هیچ فرمی" : String.join("، ", names);
            };
            return new FormScopeView(scope.mode().name(), summary, names,
                    scope.formIds().stream().sorted().map(String::valueOf).collect(Collectors.joining(" ")));
        }
    }

    private Map<Long, FormScopeView> formScopeViews(List<ApiKey> keys, List<FormDefinition> forms) {
        Map<Long, FormDefinition> formById = forms.stream()
                .collect(Collectors.toMap(FormDefinition::getId, Function.identity()));
        Map<Long, FormScopeView> out = new HashMap<>();
        apiKeyScopeService.formScopesOf(keys).forEach((id, scope) -> out.put(id, FormScopeView.of(scope, formById)));
        return out;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/integration-keys')")
    public String list(@RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       @RequestParam(required = false) Long usageKeyId,
                       @RequestParam(defaultValue = "0") int usagePage,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var keys = apiKeyService.list(q, WebListSupport.pageable(page, pageSize));

        // A second list on one page needs its own page parameter, or the two pagers move
        // together and the operator loses their place in the one they were not looking at
        // (AGENTS.md §9d). Hence usagePage alongside page.
        Pageable usagePageable = PageRequest.of(Math.max(0, usagePage), USAGE_PAGE_SIZE);
        var usage = usageKeyId == null
                ? apiKeyUsageRepository.findAllByOrderByRequestedAtDesc(usagePageable)
                : apiKeyUsageRepository.findByApiKeyIdOrderByRequestedAtDesc(usageKeyId, usagePageable);

        List<LogSheetCategory> categories = categoryService.findAllForPicker();
        Map<Long, LogSheetCategory> categoryById = categories.stream()
                .collect(Collectors.toMap(LogSheetCategory::getId, Function.identity()));
        Map<Long, ScopeView> scopes = new HashMap<>();
        apiKeyScopeService.scopesOf(keys.getContent())
                .forEach((id, scope) -> scopes.put(id, ScopeView.of(scope, categoryById)));

        model.addAttribute("activePage", "integration-keys");
        model.addAttribute("keys", keys.getContent());
        model.addAttribute("keyScopes", scopes);
        model.addAttribute("scopeCategories", categories);
        model.addAttribute("scopeStatuses", SCOPE_STATUSES);
        List<FormDefinition> forms = formDefinitionService.findAllForPicker();
        model.addAttribute("scopeForms", forms);
        model.addAttribute("keyFormScopes", formScopeViews(keys.getContent(), forms));
        model.addAttribute("usage", usage.getContent());
        model.addAttribute("usagePage", usage.getNumber());
        model.addAttribute("usageTotalPages", usage.getTotalPages());
        model.addAttribute("usageKeyId", usageKeyId);
        model.addAttribute("now", System.currentTimeMillis());
        WebListSupport.addPagination(model, keys, q, page, pageSize);
        return "integration-keys";
    }

    /**
     * «خروجی اکسل» (roadmap §67): the keys as the page lists them (its search, newest first) and
     * the request log — one key's when {@code usageKeyId} is set, as on the page — newest first,
     * each up to the export ceiling. <b>Never</b> the key, its hash or its key id: the prefix is the
     * only part of a key ever written, as on the page. Reuses {@code GET:/integration-keys}.
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/integration-keys')")
    public void export(@RequestParam(required = false) String q,
                       @RequestParam(required = false) Long usageKeyId,
                       HttpServletResponse response) throws IOException {
        long now = System.currentTimeMillis();
        var keys = apiKeyService.list(q, exportSupport.newestFirst());
        Map<Long, LogSheetCategory> categoryById = categoryService.findAllForPicker().stream()
                .collect(Collectors.toMap(LogSheetCategory::getId, Function.identity()));
        Map<Long, ScopeView> scopes = new HashMap<>();
        apiKeyScopeService.scopesOf(keys.getContent())
                .forEach((id, scope) -> scopes.put(id, ScopeView.of(scope, categoryById)));
        Map<Long, FormScopeView> formScopes = formScopeViews(keys.getContent(), formDefinitionService.findAllForPicker());
        List<Object[]> keyRows = ListExportSupport.rows(keys, k -> {
            ScopeView scope = scopes.get(k.getId());
            FormScopeView formScope = formScopes.get(k.getId());
            boolean unrestricted = scope == null || scope.unrestricted();
            return new Object[]{
                    k.getId(), k.getClientName(), k.getPrefix(), k.getDescription(),
                    exportSupport.date(k.getCreatedAt()),
                    k.getExpiresAt() == null ? "بدون انقضا" : exportSupport.date(k.getExpiresAt()),
                    k.getLastUsedAt() == null ? "استفاده نشده" : exportSupport.date(k.getLastUsedAt()),
                    keyStatus(k, now), k.getRevokeReason(),
                    unrestricted ? "همه لاگ‌شیت‌ها"
                            : (scope.categoryNames().isEmpty() ? "همه" : String.join("، ", scope.categoryNames())),
                    unrestricted ? ""
                            : (scope.statusLabels().isEmpty() ? "همه وضعیت‌های پایانی" : String.join("، ", scope.statusLabels())),
                    formScope == null ? "بدون دسترسی به فرم‌ها" : formScope.summary(),
                    k.isAttachmentAccess() ? "مجاز" : "فقط مشخصات"
            };
        });
        Pageable usagePage = exportSupport.unsorted();
        var usage = usageKeyId == null
                ? apiKeyUsageRepository.findAllByOrderByRequestedAtDesc(usagePage)
                : apiKeyUsageRepository.findByApiKeyIdOrderByRequestedAtDesc(usageKeyId, usagePage);
        List<Object[]> usageRows = ListExportSupport.rows(usage, u -> new Object[]{
                u.getId(), exportSupport.date(u.getRequestedAt()), u.getClientName() == null ? "ناشناس" : u.getClientName(),
                u.getMethod() + " " + u.getPath(), u.getQueryString(),
                outcomeLabel(u.getOutcome() == null ? null : u.getOutcome().name()), u.getStatusCode(),
                u.getResultCount(), u.getDurationMs(), u.getIpAddress()
        });
        exportSupport.writeSheets(response, "integration-keys-export.xlsx", List.of(
                new ExcelUtils.ReportSheet("کلیدها", new String[]{
                        "شناسه", "سیستم مقصد", "پیشوند کلید", "توضیح", "ساخت", "انقضا", "آخرین استفاده", "وضعیت",
                        "دلیل ابطال", "دستهٔ مجاز", "وضعیت مجاز", "فرم‌های مجاز", "دریافت فایل پیوست"
                }, keyRows),
                new ExcelUtils.ReportSheet("درخواست‌ها", new String[]{
                        "شناسه", "زمان", "سیستم", "درخواست", "فیلترها", "نتیجه", "کد پاسخ", "تعداد رکورد",
                        "مدت (ms)", "IP"
                }, usageRows)));
    }

    /** As the page's badges read. */
    static String keyStatus(com.hnp.backendofflinefirst.entity.ApiKey k, long now) {
        if (k.isRevoked()) {
            return "ابطال شده";
        }
        if (k.isExpiredAt(now)) {
            return "منقضی";
        }
        return k.isActive() ? "فعال" : "غیرفعال";
    }

    static String outcomeLabel(String outcome) {
        if (outcome == null) {
            return "خطا";
        }
        return switch (outcome) {
            case "OK" -> "موفق";
            case "MISSING_KEY" -> "بدون کلید";
            case "INVALID_KEY" -> "کلید نامعتبر";
            case "DISABLED_KEY" -> "کلید غیرفعال";
            case "REVOKED_KEY" -> "کلید ابطال‌شده";
            case "EXPIRED_KEY" -> "کلید منقضی";
            case "BAD_REQUEST" -> "درخواست نادرست";
            case "FORBIDDEN" -> "خارج از محدوده کلید";
            case "THROTTLED" -> "دانلود هم‌زمان بیش از حد";
            case "NOT_FOUND" -> "یافت نشد";
            default -> "خطا";
        };
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/integration-keys')")
    public String create(@RequestParam String clientName,
                         @RequestParam(required = false) String description,
                         @RequestParam(required = false) String expiresAt,
                         @RequestParam(required = false) List<Long> categoryIds,
                         @RequestParam(required = false) List<String> statuses,
                         @RequestParam(required = false) String formScope,
                         @RequestParam(required = false) List<Long> formIds,
                         @RequestParam(defaultValue = "false") boolean attachmentAccess,
                         @RequestParam(defaultValue = "false") boolean needStatusWrite,
                         RedirectAttributes ra) {
        try {
            // The panel is Persian throughout, so the expiry field is the shared Jalali
            // datetime picker and its value arrives in the same shape every other form uses.
            Long expiry = dateUtils.parseInput(expiresAt);
            IntegrationKeyScope scope = apiKeyScopeService.parse(categoryIds, statuses);
            IntegrationFormScope forms = apiKeyScopeService.parseFormScope(formScope, formIds);
            var issued = apiKeyService.create(clientName, description, expiry, scope, forms, attachmentAccess,
                    SecurityUtils.currentUserId());
            if (needStatusWrite) {
                apiKeyService.setNeedStatusWrite(issued.key().getId(), true, SecurityUtils.currentUserId());
            }
            // Flash, so it survives exactly one redirect and then no longer exists anywhere.
            ra.addFlashAttribute("createdApiKey", issued.apiKey());
            ra.addFlashAttribute("createdApiKeyClient", issued.key().getClientName());
            ra.addFlashAttribute("successMessage",
                    FaMessages.integrationKeyCreated(issued.key().getClientName()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/integration-keys";
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("hasAuthority('POST:/integration-keys/{id}/status')")
    public String setStatus(@PathVariable Long id,
                            @RequestParam boolean active,
                            RedirectAttributes ra) {
        try {
            apiKeyService.setActive(id, active, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage",
                    active ? FaMessages.integrationKeyEnabled() : FaMessages.integrationKeyDisabled());
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/integration-keys";
    }

    /**
     * Changes what an issued key may read. Nothing ticked in a dimension is «everything» in it,
     * which the dialog says beside the boxes.
     */
    @PostMapping("/{id}/scope")
    @PreAuthorize("hasAuthority('POST:/integration-keys/{id}/scope')")
    public String setScope(@PathVariable Long id,
                           @RequestParam(required = false) List<Long> categoryIds,
                           @RequestParam(required = false) List<String> statuses,
                           @RequestParam(required = false) String formScope,
                           @RequestParam(required = false) List<Long> formIds,
                           @RequestParam(defaultValue = "false") boolean attachmentAccess,
                           @RequestParam(defaultValue = "false") boolean needStatusWrite,
                           RedirectAttributes ra) {
        try {
            // Both scopes and the attachment grant in one transaction: the dialog edits them
            // together (V68, V69). An unticked box posts nothing, which is «not allowed».
            apiKeyService.updateScope(id, apiKeyScopeService.parse(categoryIds, statuses),
                    apiKeyScopeService.parseFormScope(formScope, formIds), attachmentAccess,
                    SecurityUtils.currentUserId());
            apiKeyService.setNeedStatusWrite(id, needStatusWrite, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", FaMessages.integrationKeyScopeUpdated());
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/integration-keys";
    }

    @PostMapping("/{id}/revoke")
    @PreAuthorize("hasAuthority('POST:/integration-keys/{id}/revoke')")
    public String revoke(@PathVariable Long id,
                         @RequestParam(required = false) String reason,
                         RedirectAttributes ra) {
        try {
            ApiKey key = apiKeyService.revoke(id, reason, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", FaMessages.integrationKeyRevoked());
            ra.addFlashAttribute("revokedClient", key.getClientName());
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/integration-keys";
    }
}
