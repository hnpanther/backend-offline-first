package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.DeliveryErrorText;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.hnp.backendofflinefirst.domain.AlarmWebhookEvents;
import com.hnp.backendofflinefirst.domain.AlarmWebhookRuleScope;
import com.hnp.backendofflinefirst.domain.AlarmWebhookState;
import com.hnp.backendofflinefirst.entity.AlarmRule;
import com.hnp.backendofflinefirst.entity.AlarmWebhookEndpoint;
import com.hnp.backendofflinefirst.repository.AlarmWebhookDeliveryRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.alarm.AlarmRuleService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookDispatcher;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookEndpointService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookEndpointService.Form;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The alarm webhook receivers (V21): register, edit, switch off, test, delete — and the log of
 * what was sent to them.
 *
 * <p><b>What the page never shows.</b> An endpoint's API key and signing secret after they are
 * saved (the secret is shown once, as a flash attribute, when it is created or regenerated); a
 * receiver's response body (only its status code is kept); and, to anyone who may only look, the
 * endpoint's full address — the list shows scheme, host and port, because a receiver's path or
 * query often <em>is</em> its credential. The full address appears in the edit form, to those who
 * may edit.
 */
@Controller
@RequiredArgsConstructor
public class AlarmWebhookWebController {

    private final AlarmWebhookEndpointService endpointService;
    private final AlarmWebhookDeliveryRepository deliveryRepository;
    private final AlarmWebhookDispatcher dispatcher;
    private final AlarmWebhookTargetPolicy targetPolicy;
    private final AlarmRuleService ruleService;
    private final ListExportSupport exportSupport;

    /** Persian names of the events, for the checkboxes and the list. */
    static final Map<String, String> EVENT_LABELS = Map.of(
            AlarmWebhookEvents.ALARM_RAISED, "ایجاد آلارم",
            AlarmWebhookEvents.ALARM_ESCALATED, "تشدید آلارم",
            AlarmWebhookEvents.ALARM_REPEATED, "تکرار تخطی",
            AlarmWebhookEvents.WEBHOOK_TEST, "ارسال آزمایشی");

    public record EventOption(String name, String label) {}

    /** One alarm rule a receiver can be for — the default rule first, labelled for what it covers. */
    public record RuleOption(Long id, String label, boolean defaultRule, boolean active) {

        static RuleOption of(AlarmRule rule) {
            String label = rule.isDefaultRule()
                    ? "قاعده عمومی (همه پارامترهای بدون قاعده اختصاصی)"
                    : rule.getName();
            return new RuleOption(rule.getId(), label, rule.isDefaultRule(), rule.isActive());
        }
    }

    /** One endpoint as the list shows it — nothing secret, and no path or query. */
    public record EndpointView(Long id, String name, String target, boolean https, boolean active,
                               boolean hasApiKey, boolean includeContactDetails, List<String> eventLabels,
                               boolean allRules, List<String> ruleLabels) {

        static EndpointView of(AlarmWebhookEndpoint e, Set<Long> ruleIds, Map<Long, RuleOption> rules) {
            Set<String> events = AlarmWebhookEvents.parse(e.getEventTypes());
            List<String> labels = events.isEmpty()
                    ? List.of("همه رویدادها")
                    : AlarmWebhookEvents.SUBSCRIBABLE.stream().filter(events::contains).map(EVENT_LABELS::get).toList();
            boolean allRules = e.getRuleScope() != AlarmWebhookRuleScope.SELECTED;
            List<String> ruleLabels = allRules || ruleIds == null ? List.of()
                    : ruleIds.stream()
                        .map(id -> rules.containsKey(id) ? rules.get(id).label() : "#" + id)
                        .toList();
            return new EndpointView(e.getId(), e.getName(), AlarmWebhookEndpointService.displayTarget(e.getUrl()),
                    e.getUrl().regionMatches(true, 0, "https://", 0, 8), e.isActive(),
                    e.getApiKey() != null && !e.getApiKey().isBlank(), e.isIncludeContactDetails(), labels,
                    allRules, ruleLabels);
        }
    }

    @GetMapping("/alarm-webhooks")
    @PreAuthorize("hasAuthority('GET:/alarm-webhooks')")
    public String page(@RequestParam(required = false) Long edit,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        List<AlarmWebhookEndpoint> endpoints = endpointService.all();
        AlarmWebhookEndpoint editing = edit == null ? null
                : endpoints.stream().filter(e -> e.getId().equals(edit)).findFirst().orElse(null);
        Map<Long, Set<Long>> rulesByEndpoint = endpointService.rulesByEndpoint(endpoints);
        // The default rule first, then the specific ones by name — the order the picker shows.
        Map<Long, RuleOption> ruleOptions = new LinkedHashMap<>();
        ruleService.all().stream()
                .sorted(Comparator.comparing((AlarmRule r) -> !r.isDefaultRule())
                        .thenComparing(AlarmRule::getName, Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(rule -> ruleOptions.put(rule.getId(), RuleOption.of(rule)));

        model.addAttribute("activePage", "alarm-webhooks");
        model.addAttribute("endpoints", endpoints.stream()
                .map(e -> EndpointView.of(e, rulesByEndpoint.get(e.getId()), ruleOptions)).toList());
        model.addAttribute("ruleOptions", List.copyOf(ruleOptions.values()));
        model.addAttribute("editingRuleIds", editing == null ? Set.of()
                : rulesByEndpoint.getOrDefault(editing.getId(), Set.of()));
        model.addAttribute("editingAllRules", editing == null || editing.getRuleScope() != AlarmWebhookRuleScope.SELECTED);
        model.addAttribute("editing", editing);
        model.addAttribute("editingEvents", editing == null ? Set.of() : AlarmWebhookEvents.parse(editing.getEventTypes()));
        model.addAttribute("eventOptions", AlarmWebhookEvents.SUBSCRIBABLE.stream()
                .map(name -> new EventOption(name, EVENT_LABELS.get(name))).toList());
        model.addAttribute("eventLabels", EVENT_LABELS);
        model.addAttribute("allowedHosts", targetPolicy.allowedHosts());
        model.addAttribute("webhooksBlockedUntilAllowList", targetPolicy.blockedUntilAllowListIsSet());
        var deliveries = deliveryRepository.findAllByOrderByIdDesc(WebListSupport.unsortedPageable(page, size));
        model.addAttribute("deliveries", deliveries.getContent());
        WebListSupport.addPagination(model, deliveries, null, page, deliveries.getSize());
        // The log is the second card of a long page: its links come back to it, not to the top.
        model.addAttribute("listAnchor", "#deliveries");
        model.addAttribute("pendingDeliveries", deliveryRepository.countByState(AlarmWebhookState.PENDING));
        model.addAttribute("failedDeliveries", deliveryRepository.countByState(AlarmWebhookState.FAILED));
        return "alarm-webhooks";
    }

    /**
     * «خروجی اکسل» (roadmap §67): the receivers as the page lists them and the delivery log,
     * newest first, up to the export ceiling, whatever page is open. <b>Never</b> the API key, the signing secret or a payload —
     * the payload carries supervisors' phone numbers — not even masked: «کلید API» says only
     * whether one is set, as on the page. Reuses {@code GET:/alarm-webhooks}.
     */
    @GetMapping("/alarm-webhooks/export")
    @PreAuthorize("hasAuthority('GET:/alarm-webhooks')")
    public void export(HttpServletResponse response) throws IOException {
        List<AlarmWebhookEndpoint> endpoints = endpointService.all();
        Map<Long, Set<Long>> rulesByEndpoint = endpointService.rulesByEndpoint(endpoints);
        Map<Long, RuleOption> ruleOptions = new LinkedHashMap<>();
        ruleService.all().forEach(rule -> ruleOptions.put(rule.getId(), RuleOption.of(rule)));
        List<Object[]> receivers = new java.util.ArrayList<>();
        for (AlarmWebhookEndpoint endpoint : endpoints) {
            EndpointView e = EndpointView.of(endpoint, rulesByEndpoint.get(endpoint.getId()), ruleOptions);
            receivers.add(new Object[]{
                    e.id(), e.name(), e.target(), String.join("، ", e.eventLabels()),
                    e.allRules() ? "همه آلارم‌ها" : String.join("، ", e.ruleLabels()),
                    e.hasApiKey() ? "تنظیم شده" : "—", ListExportSupport.yesNo(e.includeContactDetails()),
                    e.active() ? "فعال" : "غیرفعال"
            });
        }
        List<Object[]> deliveries = ListExportSupport.rows(
                deliveryRepository.findAllByOrderByIdDesc(exportSupport.unsorted()), d -> new Object[]{
                        d.getId(), exportSupport.date(d.getCreatedAt()), d.getEndpointName(),
                        EVENT_LABELS.getOrDefault(d.getEventType(), d.getEventType()), d.getAlarmId(),
                        deliveryStateLabel(d.getState()), d.getAttempts(), d.getLastStatusCode(), DeliveryErrorText.wordingOf(d.getLastError()),
                        exportSupport.date(d.getDeliveredAt())
                });
        exportSupport.writeSheets(response, "alarm-webhooks-export.xlsx", List.of(
                new ExcelUtils.ReportSheet("گیرنده‌ها", new String[]{
                        "شناسه", "نام", "مقصد", "رویدادها", "آلارم‌ها", "کلید API", "تلفن سرپرستان", "وضعیت"
                }, exportSupport.capped(receivers)),
                new ExcelUtils.ReportSheet("ارسال‌ها", new String[]{
                        "شناسه", "زمان ایجاد", "گیرنده", "رویداد", "شمارهٔ آلارم", "وضعیت", "تلاش",
                        "آخرین کد پاسخ", "آخرین خطا", "زمان تحویل"
                }, deliveries)));
    }

    static String deliveryStateLabel(AlarmWebhookState state) {
        if (state == null) {
            return "";
        }
        return switch (state.name()) {
            case "DELIVERED" -> "ارسال شد";
            case "FAILED" -> "ناموفق";
            default -> "در صف";
        };
    }

    @PostMapping("/alarm-webhooks")
    @PreAuthorize("hasAuthority('POST:/alarm-webhooks')")
    public String create(@RequestParam(required = false) String name,
                         @RequestParam(required = false) String url,
                         @RequestParam(required = false) String apiKey,
                         @RequestParam(defaultValue = "false") boolean includeContactDetails,
                         @RequestParam(required = false) List<String> eventTypes,
                         @RequestParam(defaultValue = "false") boolean active,
                         @RequestParam(required = false) String ruleScope,
                         @RequestParam(required = false) List<Long> ruleIds,
                         RedirectAttributes ra) {
        try {
            var created = endpointService.create(
                    new Form(name, url, apiKey, false, includeContactDetails, eventTypes, active,
                            AlarmWebhookRuleScope.parse(ruleScope), ruleIds),
                    SecurityUtils.currentUserId());
            flashSecret(ra, created);
            ra.addFlashAttribute("successMessage", "وب‌هوک «" + created.endpoint().getName() + "» ثبت شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        } catch (DataIntegrityViolationException e) {
            // Two administrators saving the same name at once: ux_alarm_webhook_endpoints_name_lower.
            ra.addFlashAttribute("errorMessage", ErrorTranslator.dataIntegrityViolation(e));
        }
        return "redirect:/alarm-webhooks";
    }

    @PostMapping("/alarm-webhooks/{id}")
    @PreAuthorize("hasAuthority('POST:/alarm-webhooks/{id}')")
    public String update(@PathVariable Long id,
                         @RequestParam(required = false) String name,
                         @RequestParam(required = false) String url,
                         @RequestParam(required = false) String apiKey,
                         @RequestParam(defaultValue = "false") boolean clearApiKey,
                         @RequestParam(defaultValue = "false") boolean includeContactDetails,
                         @RequestParam(required = false) List<String> eventTypes,
                         @RequestParam(defaultValue = "false") boolean active,
                         @RequestParam(required = false) String ruleScope,
                         @RequestParam(required = false) List<Long> ruleIds,
                         RedirectAttributes ra) {
        try {
            endpointService.update(id, new Form(name, url, apiKey, clearApiKey, includeContactDetails, eventTypes,
                            active, AlarmWebhookRuleScope.parse(ruleScope), ruleIds),
                    SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "وب‌هوک ذخیره شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        } catch (DataIntegrityViolationException e) {
            // Two administrators saving the same name at once: ux_alarm_webhook_endpoints_name_lower.
            ra.addFlashAttribute("errorMessage", ErrorTranslator.dataIntegrityViolation(e));
            return "redirect:/alarm-webhooks?edit=" + id;
        }
        return "redirect:/alarm-webhooks";
    }

    @PostMapping("/alarm-webhooks/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/alarm-webhooks/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            endpointService.delete(id, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "وب‌هوک حذف شد؛ ارسال‌های در صف آن ناموفق علامت خوردند و سابقه ارسال‌ها باقی است.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/alarm-webhooks";
    }

    @PostMapping("/alarm-webhooks/{id}/secret")
    @PreAuthorize("hasAuthority('POST:/alarm-webhooks/{id}/secret')")
    public String regenerateSecret(@PathVariable Long id, RedirectAttributes ra) {
        try {
            flashSecret(ra, endpointService.regenerateSecret(id, SecurityUtils.currentUserId()));
            ra.addFlashAttribute("successMessage",
                    "کلید امضای جدید ساخته شد؛ از درخواست بعدی با همین کلید امضا می‌شود و کلید قبلی دیگر معتبر نیست.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/alarm-webhooks";
    }

    @PostMapping("/alarm-webhooks/{id}/test")
    @PreAuthorize("hasAuthority('POST:/alarm-webhooks/{id}/test')")
    public String test(@PathVariable Long id, RedirectAttributes ra) {
        try {
            endpointService.queueTest(id, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage",
                    "درخواست آزمایشی در صف قرار گرفت؛ نتیجه چند ثانیه بعد در جدول ارسال‌ها دیده می‌شود.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/alarm-webhooks";
    }

    /** Resends a FAILED delivery. Same authority as before V21; the page it returns to moved here. */
    @PostMapping("/alarm-deliveries/{id}/retry")
    @PreAuthorize("hasAuthority('POST:/alarm-deliveries/{id}/retry')")
    public String retry(@PathVariable Long id,
                        @RequestParam(required = false) String from,
                        RedirectAttributes ra) {
        try {
            dispatcher.retry(id);
            ra.addFlashAttribute("successMessage", "ارسال دوباره در صف قرار گرفت.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return backTo(from);
    }

    /**
     * «ارسال دوبارهٔ همهٔ ناموفق‌ها» (V70) — of one receiver or of all, at most
     * {@value AlarmWebhookDispatcher#MAX_BULK_RETRY} a press. Reuses the single resend's authority:
     * it is the same decision taken for many rows (docs/security.md §4).
     */
    @PostMapping("/alarm-deliveries/retry-failed")
    @PreAuthorize("hasAuthority('POST:/alarm-deliveries/{id}/retry')")
    public String retryFailed(@RequestParam(required = false) Long endpointId, RedirectAttributes ra) {
        int queued = dispatcher.retryFailed(endpointId);
        if (queued == 0) {
            ra.addFlashAttribute("warningMessage", "ارسال ناموفقی برای فرستادن دوباره نبود.");
        } else {
            ra.addFlashAttribute("successMessage", queued + " ارسال ناموفق دوباره در صف قرار گرفت.");
        }
        return "redirect:/alarm-deliveries";
    }

    /**
     * Back to the page the button was on. A closed choice, never a URL from the request; the list
     * filters come back through {@code ListStateRedirectInterceptor} (same path as the Referer).
     */
    private static String backTo(String from) {
        return "deliveries".equals(from) ? "redirect:/alarm-deliveries" : "redirect:/alarm-webhooks";
    }

    /**
     * «ارسال‌های وب‌هوک» (V70): every delivery, newest first, filtered by state, receiver and alarm
     * — what was sent, what failed after the attempts in force and can be resent, and what is
     * waiting. Read-only beside the receivers page, so it reuses {@code GET:/alarm-webhooks}
     * (docs/security.md §4). Never a payload, a key or a secret.
     */
    @GetMapping("/alarm-deliveries")
    @PreAuthorize("hasAuthority('GET:/alarm-webhooks')")
    public String deliveries(@RequestParam(required = false) String state,
                             @RequestParam(required = false) Long endpointId,
                             @RequestParam(required = false) Long alarmId,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(required = false) Integer size,
                             Model model) {
        int pageSize = size != null ? size : com.hnp.backendofflinefirst.ui.WebListSupport.DEFAULT_SIZE;
        AlarmWebhookState stateFilter = parseState(state);
        var result = deliveryRepository.search(stateFilter, endpointId, alarmId,
                com.hnp.backendofflinefirst.ui.WebListSupport.unsortedPageable(page, pageSize));
        model.addAttribute("activePage", "alarm-webhooks");
        model.addAttribute("deliveries", result.getContent());
        model.addAttribute("stateFilter", stateFilter == null ? "" : stateFilter.name());
        model.addAttribute("endpointFilter", endpointId);
        model.addAttribute("alarmFilter", alarmId);
        List<AlarmWebhookEndpoint> endpointOptions = endpointService.all();
        model.addAttribute("endpointOptions", endpointOptions);
        model.addAttribute("endpointFilterName", endpointId == null ? null : endpointOptions.stream()
                .filter(e -> e.getId().equals(endpointId)).map(AlarmWebhookEndpoint::getName)
                .findFirst().orElse("#" + endpointId));
        model.addAttribute("eventLabels", EVENT_LABELS);
        model.addAttribute("pendingDeliveries", deliveryRepository.countByState(AlarmWebhookState.PENDING));
        model.addAttribute("failedDeliveries", deliveryRepository.countByState(AlarmWebhookState.FAILED));
        model.addAttribute("deliveredDeliveries", deliveryRepository.countByState(AlarmWebhookState.DELIVERED));
        // What the bulk resend would take: one receiver's failed rows when one is chosen.
        model.addAttribute("retryableFailed", endpointId == null
                ? deliveryRepository.countByState(AlarmWebhookState.FAILED)
                : deliveryRepository.countByEndpointIdAndState(endpointId, AlarmWebhookState.FAILED));
        model.addAttribute("maxAttempts", dispatcher.maxAttempts());
        com.hnp.backendofflinefirst.ui.WebListSupport.addPagination(model, result, null, page, pageSize);
        return "alarm-deliveries";
    }

    /** The same rows as the page, its filters through {@code filterQuery}, up to the export ceiling. */
    @GetMapping("/alarm-deliveries/export")
    @PreAuthorize("hasAuthority('GET:/alarm-webhooks')")
    public void exportDeliveries(@RequestParam(required = false) String state,
                                 @RequestParam(required = false) Long endpointId,
                                 @RequestParam(required = false) Long alarmId,
                                 HttpServletResponse response) throws IOException {
        var rows = deliveryRepository.search(parseState(state), endpointId, alarmId, exportSupport.unsorted());
        exportSupport.write(response, "alarm-deliveries-export.xlsx", "ارسال‌ها", new String[]{
                "شناسه", "زمان ایجاد", "گیرنده", "رویداد", "شمارهٔ آلارم", "وضعیت", "تلاش",
                "آخرین تلاش", "آخرین کد پاسخ", "آخرین خطا", "زمان تحویل"
        }, ListExportSupport.rows(rows, d -> new Object[]{
                d.getId(), exportSupport.date(d.getCreatedAt()), d.getEndpointName(),
                EVENT_LABELS.getOrDefault(d.getEventType(), d.getEventType()), d.getAlarmId(),
                deliveryStateLabel(d.getState()), d.getAttempts(), exportSupport.date(d.getLastAttemptAt()),
                d.getLastStatusCode(), DeliveryErrorText.wordingOf(d.getLastError()), exportSupport.date(d.getDeliveredAt())
        }));
    }

    /** A state name, or null for «همه». An unknown word is «همه», never an error page. */
    static AlarmWebhookState parseState(String state) {
        if (state == null || state.isBlank()) {
            return null;
        }
        try {
            return AlarmWebhookState.valueOf(state.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Flash only: it survives one redirect and then exists nowhere, like a new integration key. */
    private static void flashSecret(RedirectAttributes ra, AlarmWebhookEndpointService.WithSecret issued) {
        ra.addFlashAttribute("createdSigningSecret", issued.signingSecret());
        ra.addFlashAttribute("createdSigningSecretEndpoint", issued.endpoint().getName());
    }
}
