package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.web.support.NewestFirst;
import com.hnp.backendofflinefirst.domain.AlarmListFilter;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AlarmEvent;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AlarmWebhookDeliveryRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.OperationalListExportService;
import com.hnp.backendofflinefirst.service.alarm.AlarmService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.ui.WebRedirectSupport;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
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

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The supervisor's alarm queue, one alarm's page, and the two decisions.
 *
 * <p>Scope and the decision rules are {@link AlarmService}'s; this class only renders and routes.
 * The detail page reuses {@code GET:/alarms} — seeing the queue and seeing one of its rows are one
 * permission, as the log-sheet export reuses the list's.
 */
@Controller
@RequestMapping("/alarms")
@RequiredArgsConstructor
public class AlarmWebController {

    private final AlarmService alarmService;
    private final AssetEntryRepository assetEntryRepository;
    private final OperationalUnitRepository operationalUnitRepository;
    private final UserRepository userRepository;
    private final AlarmWebhookDeliveryRepository deliveryRepository;
    private final OperationalListExportService exportService;
    private final com.hnp.backendofflinefirst.ui.AssetFilterSupport assetFilterSupport;
    private final com.hnp.backendofflinefirst.ui.FormFilingLabels formFilingLabels;
    private final com.hnp.backendofflinefirst.service.MaintenanceNeedService needService;
    private final com.hnp.backendofflinefirst.service.AlarmRaisedRounds alarmRaisedRounds;

    /**
     * Whether the queue offers «دیدم — در حال پیگیری» on each row. Off (2026-11-18): an alarm is
     * acknowledged only on its detail page, so nobody acknowledges one without opening it. The form
     * is still in {@code alarms.html}; set this to {@code true} to bring it back. The endpoint and
     * its permission are unchanged either way.
     */
    static final boolean LIST_ACKNOWLEDGE_ENABLED = false;

    /**
     * The queue. Every filter — {@code state}, {@code severity}, {@code assetId} and the text
     * search {@code q} — is read by {@link AlarmListFilter}, the same object the export reads, and
     * a bad value falls back to the default: a mistyped query parameter is not an error page.
     */
    @GetMapping
    @PreAuthorize("hasAuthority('GET:/alarms')")
    public String list(@RequestParam Map<String, String> params,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        AlarmListFilter filter = AlarmListFilter.fromParameters(params);
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Page<Alarm> result = alarmService.findVisible(filter, WebListSupport.unsortedPageable(page, pageSize));

        model.addAttribute("activePage", "alarms");
        model.addAttribute("listAcknowledge", LIST_ACKNOWLEDGE_ENABLED);
        model.addAttribute("alarms", result.getContent());
        model.addAttribute("stateFilter", filter.state());
        model.addAttribute("severityFilter", filter.severityName());
        model.addAttribute("textFilter", filter.q() == null ? "" : filter.q());
        // The picker's label comes from the caller's own asset scope (AssetFilterSupport), so an
        // asset with no alarm yet is still named; one the caller may not see shows only its id.
        model.addAttribute("assetFilter", filter.assetId());
        model.addAttribute("assetFilterName", assetFilterSupport.labelOf(filter.assetId()));
        model.addAttribute("openCount", alarmService.countVisible(AlarmState.OPEN));
        model.addAttribute("acknowledgedCount", alarmService.countVisible(AlarmState.ACKNOWLEDGED));
        WebListSupport.addPagination(model, result, null, page, pageSize);
        addLookups(model, result.getContent(), List.of());
        return "alarms";
    }

    /**
     * The queue as an Excel file: exactly the rows the page shows for the same parameters, in the
     * same order and scope, up to the export ceiling. Reuses {@code GET:/alarms} (security.md §4).
     */
    /**
     * The asset picker of the filter: assets the caller may see, by code or name. Reuses
     * {@code GET:/alarms} (security.md §4): it serves only this page's filter.
     */
    @GetMapping("/options/assets")
    @PreAuthorize("hasAuthority('GET:/alarms')")
    @org.springframework.web.bind.annotation.ResponseBody
    public List<com.hnp.backendofflinefirst.dto.SelectOptionDto> assetOptions(
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "30") int limit) {
        return assetFilterSupport.options(q, limit);
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/alarms')")
    public void export(@RequestParam Map<String, String> params, HttpServletResponse response) throws IOException {
        exportService.exportAlarms(AlarmListFilter.fromParameters(params), response);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('GET:/alarms')")
    public String detail(@PathVariable Long id, Model model, RedirectAttributes ra) {
        Alarm alarm;
        try {
            alarm = alarmService.requireVisible(id);
        } catch (IllegalArgumentException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/alarms";
        }
        List<AlarmEvent> events = alarmService.timeline(id);
        model.addAttribute("activePage", "alarms");
        model.addAttribute("alarm", alarm);
        model.addAttribute("events", NewestFirst.of(events));
        // State and attempts only. The payload carries supervisors' phone numbers and is not
        // shown to everyone who can see the alarm.
        model.addAttribute("deliveries", NewestFirst.of(deliveryRepository.findByAlarmIdOrderByIdAsc(id)));
        // V67: the needs raised from this alarm, and what the «ثبت نیاز نگهداری» form offers.
        model.addAttribute("alarmNeeds", needService.forAlarm(id));
        // V70: the custom rounds raised from this alarm that this viewer may open.
        model.addAttribute("alarmRounds", alarmRaisedRounds.visibleFor(id));
        model.addAttribute("canIssueAlarmRound",
                com.hnp.backendofflinefirst.security.SecurityUtils.hasPermission("POST:/log-sheets/custom"));
        model.addAttribute("needTypesFromList", needService.typesFromList());
        model.addAttribute("needTypeOptions", needService.needTypeOptions());
        model.addAttribute("needPriorities", com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority.values());
        model.addAttribute("needDefaultPriority",
                com.hnp.backendofflinefirst.service.MaintenanceNeedService.priorityOf(alarm).name());
        model.addAttribute("needDefaultDescription",
                com.hnp.backendofflinefirst.service.MaintenanceNeedService.defaultDescription(alarm));
        addLookups(model, List.of(alarm), events);
        return "alarm-detail";
    }

    /**
     * Raise a maintenance need from this alarm (V67): the work an alarm calls for, tracked on the
     * need's own page from here on. The actor must see the alarm; the need takes its unit.
     */
    @PostMapping("/{id}/maintenance-need")
    @PreAuthorize("hasAuthority('POST:/alarms/{id}/maintenance-need')")
    public String raiseNeed(@PathVariable Long id,
                            @RequestParam(required = false) String typeCode,
                            @RequestParam(required = false) String typeText,
                            @RequestParam(required = false) String priority,
                            @RequestParam(required = false) String description,
                            RedirectAttributes ra) {
        try {
            var need = needService.raiseFromAlarm(id, typeCode, typeText, priority, description,
                    SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "نیاز نگهداری #" + need.getId()
                    + " ثبت شد؛ پیگیری کار از صفحهٔ همان نیاز انجام می‌شود.");
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Two presses at once: the unique index answered for the slower one.
            ra.addFlashAttribute("errorMessage", "برای این آلارم نیاز نگهداری از این نوع همین حالا ثبت شد.");
        } catch (IllegalArgumentException | IllegalStateException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/alarms/" + id;
    }

    @PostMapping("/{id}/acknowledge")
    @PreAuthorize("hasAuthority('POST:/alarms/{id}/acknowledge')")
    public String acknowledge(@PathVariable Long id,
                              @RequestParam(required = false) String comment,
                              @RequestParam(required = false) String returnTo,
                              RedirectAttributes ra) {
        try {
            alarmService.acknowledge(id, SecurityUtils.currentUserId(), comment);
            ra.addFlashAttribute("successMessage", "آلارم به‌عنوان «دیده‌شده» ثبت شد.");
        } catch (ObjectOptimisticLockingFailureException e) {
            ra.addFlashAttribute("errorMessage", "این آلارم همین حالا تغییر کرد؛ دوباره نگاه کنید.");
        } catch (IllegalArgumentException | IllegalStateException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:" + safeReturn(returnTo, id);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAuthority('POST:/alarms/{id}/close')")
    public String close(@PathVariable Long id,
                        @RequestParam(required = false) String comment,
                        @RequestParam(required = false) String returnTo,
                        RedirectAttributes ra) {
        try {
            alarmService.close(id, SecurityUtils.currentUserId(), comment);
            ra.addFlashAttribute("successMessage", "آلارم بسته شد.");
        } catch (ObjectOptimisticLockingFailureException e) {
            ra.addFlashAttribute("errorMessage", "این آلارم همین حالا تغییر کرد؛ دوباره نگاه کنید.");
        } catch (IllegalArgumentException | IllegalStateException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:" + safeReturn(returnTo, id);
    }

    /**
     * Only a path inside this application. A {@code returnTo} taken verbatim is an open redirect:
     * a link that logs a supervisor's click somewhere else after doing what they asked.
     */
    static String safeReturn(String returnTo, Long id) {
        return WebRedirectSupport.safeReturn(returnTo, "/alarms/" + id);
    }

    /** One query per dimension for the whole page — never one per row. */
    private void addLookups(Model model, List<Alarm> alarms, List<AlarmEvent> events) {
        Set<Long> assetIds = alarms.stream().map(Alarm::getAssetId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> unitIds = alarms.stream().map(Alarm::getOperationalUnitId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> userIds = new HashSet<>();
        for (Alarm alarm : alarms) {
            addIfPresent(userIds, alarm.getAcknowledgedByUserId());
            addIfPresent(userIds, alarm.getClosedByUserId());
        }
        for (AlarmEvent event : events) {
            addIfPresent(userIds, event.getActorUserId());
        }
        Map<Long, AssetEntry> assetById = assetIds.isEmpty() ? Map.of()
                : assetEntryRepository.findAllById(assetIds).stream()
                        .collect(Collectors.toMap(AssetEntry::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        Map<Long, OperationalUnit> unitById = unitIds.isEmpty() ? Map.of()
                : operationalUnitRepository.findAllById(unitIds).stream()
                        .collect(Collectors.toMap(OperationalUnit::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        Map<Long, User> userById = userIds.isEmpty() ? Map.of()
                : userRepository.findAllById(userIds).stream()
                        .collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        model.addAttribute("assetById", assetById);
        model.addAttribute("unitById", unitById);
        model.addAttribute("userById", userById);
        // The title of each filing an alarm or event names (fragments/reading-source).
        Set<Long> submissionIds = new HashSet<>();
        alarms.forEach(alarm -> addIfPresent(submissionIds, alarm.getFormSubmissionId()));
        events.forEach(event -> addIfPresent(submissionIds, event.getFormSubmissionId()));
        model.addAttribute("formTitleBySubmission", formFilingLabels.titlesBySubmission(submissionIds));
    }

    private static void addIfPresent(Set<Long> ids, Long id) {
        if (id != null) {
            ids.add(id);
        }
    }
}
