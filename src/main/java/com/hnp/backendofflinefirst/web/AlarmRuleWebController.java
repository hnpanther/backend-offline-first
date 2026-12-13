package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.hnp.backendofflinefirst.domain.AlarmWebhookState;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.AlarmRule;
import com.hnp.backendofflinefirst.entity.AlarmRuleAssetException;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.repository.AlarmWebhookDeliveryRepository;
import com.hnp.backendofflinefirst.repository.AlarmWebhookEndpointRepository;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.alarm.AlarmRuleService;
import com.hnp.backendofflinefirst.service.alarm.AlarmRuleService.RuleForm;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Administration of alarms: the default rule and the specific rules.
 *
 * <p>The webhook receivers and their delivery log have their own page since V21
 * ({@link AlarmWebhookWebController}); this one only says how many receivers are active and how
 * many deliveries wait or failed, with a link there.
 */
@Controller
@RequiredArgsConstructor
public class AlarmRuleWebController {

    /**
     * Two administrators saving at once can both pass the «one rule per parameter» check and meet
     * in {@code uq_alarm_rule_fields_field} (or {@code ux_alarm_rules_one_default}) at commit. The
     * index is right and the second save is refused whole; this says so instead of a 500.
     */
    static final String CONCURRENT_EDIT = "هم‌زمان قاعده دیگری همین پارامتر (یا قاعده عمومی) را ثبت کرد؛ "
            + "صفحه را دوباره باز کنید و دوباره ذخیره کنید. چیزی ذخیره نشد.";

    private final ListExportSupport exportSupport;
    private final AlarmRuleService ruleService;
    private final FieldDefinitionRepository fieldDefinitionRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final AssetAccessService assetAccessService;
    private final AssetClassRepository assetClassRepository;
    private final AlarmWebhookDeliveryRepository deliveryRepository;
    private final AlarmWebhookEndpointRepository endpointRepository;

    /**
     * One selectable parameter.
     *
     * @param searchText class, label and key together, for the picker's filter
     * @param ownerRuleId the rule that already lists it, or null
     */
    public record FieldOption(Long id, String classLabel, String label, String key, String dataType,
                              Long ownerRuleId, String ownerRuleName, String searchText) {}

    /** The picker groups parameters under their class, so «which class is this» is never a question. */
    public record FieldGroup(String classLabel, List<FieldOption> options) {}

    /** One asset whose run differs from the rule that governs its parameter. */
    public record ExceptionView(Long id, Long ruleId, String assetLabel, String parameterLabel,
                                int consecutive, Integer clearAfter) {}

    @GetMapping("/alarm-rules")
    @PreAuthorize("hasAuthority('GET:/alarm-rules')")
    public String page(@RequestParam(required = false) Long edit, Model model) {
        List<AlarmRule> rules = ruleService.all();
        Map<Long, FieldOption> optionById = fieldOptions(rules);

        AlarmRule defaultRule = rules.stream().filter(AlarmRule::isDefaultRule).findFirst().orElse(null);
        List<AlarmRule> specificRules = rules.stream()
                .filter(r -> r.getScope() == com.hnp.backendofflinefirst.domain.AlarmRuleScope.FIELDS).toList();
        // An asset rule is edited on its asset's page, never in this page's class-wide picker.
        AlarmRule editing = edit == null ? null
                : rules.stream().filter(r -> r.getId().equals(edit) && !r.isAssetRule()).findFirst().orElse(null);
        model.addAttribute("assetRuleViews", assetRuleViews(rules.stream().filter(AlarmRule::isAssetRule).toList()));

        Map<Long, List<FieldOption>> ruleFields = new LinkedHashMap<>();
        for (AlarmRule rule : specificRules) {
            ruleFields.put(rule.getId(), rule.getFieldDefinitionIds().stream()
                    .map(optionById::get).filter(java.util.Objects::nonNull).toList());
        }

        model.addAttribute("activePage", "alarm-rules");
        model.addAttribute("defaultRule", defaultRule);
        model.addAttribute("specificRules", specificRules);
        model.addAttribute("ruleFields", ruleFields);
        model.addAttribute("fieldGroups", groups(optionById.values().stream()
                .filter(o -> AlarmRuleService.ALARMABLE_TYPES.contains(o.dataType())).toList()));
        model.addAttribute("fieldCount", optionById.size());
        model.addAttribute("editing", editing);
        model.addAttribute("editingFieldIds", editing == null ? Set.of() : Set.copyOf(editing.getFieldDefinitionIds()));
        model.addAttribute("exceptionFields", exceptionFields(editing, optionById));
        model.addAttribute("exceptionsByRule", exceptionsByRule(rules, optionById));
        model.addAttribute("noFields", Set.of());
        model.addAttribute("activeWebhooks", endpointRepository.findByActiveTrueOrderByIdAsc().size());
        model.addAttribute("pendingDeliveries", deliveryRepository.countByState(AlarmWebhookState.PENDING));
        model.addAttribute("failedDeliveries", deliveryRepository.countByState(AlarmWebhookState.FAILED));
        return "alarm-rules";
    }

    /** Every alarmable parameter as the picker names it, plus any switched-off one a rule still lists. */
    private Map<Long, FieldOption> fieldOptions(List<AlarmRule> rules) {
        Map<Long, AlarmRule> owners = ruleService.ruleByField();
        Map<Long, AssetClass> classes = assetClassRepository.findAll().stream()
                .collect(Collectors.toMap(AssetClass::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        Map<Long, FieldOption> optionById = new LinkedHashMap<>();
        fieldDefinitionRepository.findAll().stream()
                .filter(f -> !f.isDeleted() && AlarmRuleService.ALARMABLE_TYPES.contains(f.getDataType()))
                .map(f -> option(f, classes, owners))
                .sorted(Comparator.comparing(FieldOption::classLabel)
                        .thenComparing(FieldOption::label, Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(o -> optionById.put(o.id(), o));
        // A rule may list a parameter switched off since; it still needs a name on this page.
        for (AlarmRule rule : rules) {
            for (Long fieldId : rule.getFieldDefinitionIds()) {
                if (!optionById.containsKey(fieldId)) {
                    fieldDefinitionRepository.findById(fieldId)
                            .ifPresent(f -> optionById.put(fieldId, option(f, classes, owners)));
                }
            }
        }
        return optionById;
    }

    /**
     * «خروجی اکسل» of the rules page (roadmap §67): the default rule, the class rules and the
     * asset rules the page lists — an asset rule outside a unit-scoped reader's units is left out,
     * as on the page — plus a second sheet of the per-asset exceptions. Reuses {@code GET:/alarm-rules}.
     */
    @GetMapping("/alarm-rules/export")
    @PreAuthorize("hasAuthority('GET:/alarm-rules')")
    public void export(HttpServletResponse response) throws IOException {
        List<AlarmRule> rules = ruleService.all();
        Map<Long, FieldOption> optionById = fieldOptions(rules);
        Map<Long, AssetRuleView> assetViews = new LinkedHashMap<>();
        assetRuleViews(rules.stream().filter(AlarmRule::isAssetRule).toList())
                .forEach(v -> assetViews.put(v.rule().getId(), v));
        List<Object[]> ruleRows = new ArrayList<>();
        for (AlarmRule rule : rules) {
            String asset = "";
            List<String> parameters;
            if (rule.isAssetRule()) {
                AssetRuleView view = assetViews.get(rule.getId());
                if (view == null) {
                    continue; // outside the reader's units, as on the page
                }
                asset = view.assetLabel();
                parameters = view.parameterLabels();
            } else if (rule.isDefaultRule()) {
                parameters = List.of("همهٔ پارامترهای بدون قاعدهٔ اختصاصی");
            } else {
                parameters = rule.getFieldDefinitionIds().stream()
                        .map(id -> {
                            FieldOption o = optionById.get(id);
                            return o == null ? "#" + id : o.classLabel() + " — " + o.label();
                        }).toList();
            }
            ruleRows.add(new Object[]{
                    rule.getId(), rule.getName(), scopeLabel(rule), asset, String.join("، ", parameters),
                    conditionText(rule), rule.getPriority() == null ? "" : rule.getPriority().labelFa(),
                    rule.isActive() ? "فعال" : "غیرفعال (ساکت)", rule.getExpectedAction()
            });
        }
        List<Object[]> exceptionRows = new ArrayList<>();
        Map<Long, String> ruleNames = new LinkedHashMap<>();
        rules.forEach(r -> ruleNames.put(r.getId(), r.getName()));
        exceptionsByRule(rules, optionById).forEach((ruleId, views) -> views.forEach(ex -> exceptionRows.add(new Object[]{
                ex.id(), ruleId, ruleNames.get(ruleId), ex.assetLabel(), ex.parameterLabel(), ex.consecutive(),
                ex.clearAfter() == null ? "مثل قاعده" : ex.clearAfter()
        })));
        exportSupport.writeSheets(response, "alarm-rules-export.xlsx", List.of(
                new ExcelUtils.ReportSheet("قواعد", new String[]{
                        "شناسه", "قاعده", "نوع", "تجهیز", "پارامترها", "شرط", "اولویت", "وضعیت", "اقدام مورد انتظار"
                }, exportSupport.capped(ruleRows)),
                new ExcelUtils.ReportSheet("استثناها", new String[]{
                        "شناسه", "شناسهٔ قاعده", "قاعده", "دارایی", "پارامتر", "قرائت پیاپی", "رفع پس از"
                }, exportSupport.capped(exceptionRows))));
    }

    /** As the pages describe a rule's condition. */
    static String conditionText(AlarmRule rule) {
        String severity = rule.getTriggerSeverity() != null && "DANGER".equals(rule.getTriggerSeverity().name())
                ? "خطر" : "هشدار یا بدتر";
        return rule.getConsecutiveReadings() + " × " + severity
                + (rule.getWindowDays() != null ? " در " + rule.getWindowDays() + " روز" : "")
                + "؛ رفع پس از " + rule.getClearAfterReadings();
    }

    static String scopeLabel(AlarmRule rule) {
        if (rule.getScope() == null) {
            return "";
        }
        return switch (rule.getScope()) {
            case ALL_FIELDS -> "قاعده عمومی";
            case FIELDS -> "قاعده اختصاصی کلاس";
            case ASSET_FIELDS -> "قاعده تجهیز";
        };
    }

    /** As the asset page's «قاعده حاکم» badge reads. */
    static String governingLabel(String source) {
        if (source == null) {
            return "بدون قاعده";
        }
        return switch (source) {
            case "ASSET" -> "قاعده تجهیز";
            case "CLASS" -> "قاعده اختصاصی کلاس";
            case "DEFAULT" -> "قاعده عمومی";
            case "OWN_ONLY_NONE" -> "فقط قواعد تجهیز";
            default -> "بدون قاعده";
        };
    }

    // ── One asset's rules (V65) ─────────────────────────────────────────────────────────────

    /** One asset rule on the main page's list: which asset, and a link to that asset's page. */
    public record AssetRuleView(AlarmRule rule, Long assetId, String assetLabel, List<String> parameterLabels) {}

    /** The asset picker on the main page submits here; the asset's own page is a path. */
    @GetMapping("/alarm-rules/assets")
    @PreAuthorize("hasAuthority('GET:/alarm-rules')")
    public String openAsset(@RequestParam(required = false) Long assetId, RedirectAttributes ra) {
        if (assetId == null) {
            ra.addFlashAttribute("errorMessage", "دارایی را انتخاب کنید.");
            return "redirect:/alarm-rules";
        }
        return "redirect:/alarm-rules/assets/" + assetId;
    }

    /**
     * One asset: which rule governs each of its parameters today and why, its own rules, and
     * whether its other parameters still follow the class and default rules. Scoped like the
     * exception form: a unit-scoped administrator is told an asset outside their units does not exist.
     */
    @GetMapping("/alarm-rules/assets/{assetId}")
    @PreAuthorize("hasAuthority('GET:/alarm-rules')")
    public String assetPage(@PathVariable Long assetId, @RequestParam(required = false) Long edit,
                            Model model, RedirectAttributes ra) {
        AssetEntry asset = assetEntryRepository.findById(assetId).orElse(null);
        if (asset == null || (SecurityUtils.isUnitScopedOnly() && assetAccessService.findReportable(assetId).isEmpty())) {
            ra.addFlashAttribute("errorMessage", "دارایی پیدا نشد.");
            return "redirect:/alarm-rules";
        }
        List<AlarmRuleService.ParameterRule> parameters = ruleService.parameterRules(asset);
        Map<Long, String> labelById = new LinkedHashMap<>();
        parameters.forEach(p -> labelById.put(p.fieldDefinitionId(), p.label()));
        List<AlarmRule> assetRules = ruleService.assetRules(assetId);
        Map<Long, List<String>> ruleParameterLabels = new LinkedHashMap<>();
        for (AlarmRule rule : assetRules) {
            ruleParameterLabels.put(rule.getId(), rule.getFieldDefinitionIds().stream()
                    .map(id -> labelById.computeIfAbsent(id, missing -> fieldDefinitionRepository.findById(missing)
                            .map(f -> (f.getLabel() != null ? f.getLabel() : f.getKey()) + " (غیرفعال)")
                            .orElse("#" + missing)))
                    .toList());
        }
        AlarmRule editing = edit == null ? null
                : assetRules.stream().filter(r -> r.getId().equals(edit)).findFirst().orElse(null);
        model.addAttribute("activePage", "alarm-rules");
        model.addAttribute("asset", asset);
        model.addAttribute("assetLabel", assetLabel(asset));
        model.addAttribute("assetClassLabel", asset.getClassId() == null ? null
                : assetClassRepository.findById(asset.getClassId()).map(AssetClass::getName).orElse(null));
        model.addAttribute("ownRulesOnly", ruleService.ownRulesOnly(assetId));
        model.addAttribute("parameters", parameters);
        model.addAttribute("assetRules", assetRules);
        model.addAttribute("ruleParameterLabels", ruleParameterLabels);
        model.addAttribute("editing", editing);
        model.addAttribute("editingFieldIds", editing == null ? Set.of() : Set.copyOf(editing.getFieldDefinitionIds()));
        // The parameters a new rule (or the one being edited) may list: those no other asset rule
        // of this asset lists, plus the edited rule's own.
        model.addAttribute("pickable", parameters.stream()
                .filter(p -> !"ASSET".equals(p.source()) || (editing != null && editing.getId().equals(p.ruleId())))
                .toList());
        return "alarm-rules-asset";
    }

    /**
     * «خروجی اکسل» of one asset's page: which rule governs each parameter, and the asset's own
     * rules. The same scope check as the page — an asset outside a unit-scoped reader's units is a
     * 404, never a file.
     */
    @GetMapping("/alarm-rules/assets/{assetId}/export")
    @PreAuthorize("hasAuthority('GET:/alarm-rules')")
    public void exportAsset(@PathVariable Long assetId, HttpServletResponse response) throws IOException {
        AssetEntry asset = assetEntryRepository.findById(assetId).orElse(null);
        if (asset == null || (SecurityUtils.isUnitScopedOnly() && assetAccessService.findReportable(assetId).isEmpty())) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        List<AlarmRuleService.ParameterRule> parameters = ruleService.parameterRules(asset);
        Map<Long, String> labelById = new LinkedHashMap<>();
        parameters.forEach(p -> labelById.put(p.fieldDefinitionId(), p.label()));
        List<Object[]> parameterRows = new ArrayList<>();
        for (AlarmRuleService.ParameterRule p : parameters) {
            parameterRows.add(new Object[]{
                    p.fieldDefinitionId(), p.label(), p.key(), governingLabel(p.source()), p.ruleId(), p.ruleName(),
                    p.silenced() ? "غیرفعال، ساکت" : "", ListExportSupport.yesNo(p.raises())
            });
        }
        List<Object[]> ruleRows = new ArrayList<>();
        for (AlarmRule rule : ruleService.assetRules(assetId)) {
            ruleRows.add(new Object[]{
                    rule.getId(), rule.getName(),
                    String.join("، ", rule.getFieldDefinitionIds().stream()
                            .map(id -> labelById.getOrDefault(id, "#" + id)).toList()),
                    conditionText(rule), rule.getPriority() == null ? "" : rule.getPriority().labelFa(),
                    rule.isActive() ? "فعال" : "غیرفعال (ساکت)", rule.getExpectedAction()
            });
        }
        exportSupport.writeSheets(response, "alarm-rules-asset-" + assetId + ".xlsx", List.of(
                new ExcelUtils.ReportSheet("پارامترها", new String[]{
                        "شناسهٔ پارامتر", "پارامتر", "کلید", "قاعده حاکم", "شناسهٔ قاعده", "نام قاعده", "یادداشت", "آلارم می‌دهد"
                }, exportSupport.capped(parameterRows)),
                new ExcelUtils.ReportSheet("قواعد تجهیز", new String[]{
                        "شناسه", "قاعده", "پارامترها", "شرط", "اولویت", "وضعیت", "اقدام مورد انتظار"
                }, exportSupport.capped(ruleRows))));
    }

    @PostMapping("/alarm-rules/assets/{assetId}")
    @PreAuthorize("hasAuthority('POST:/alarm-rules')")
    public String createForAsset(@PathVariable Long assetId,
                                 @RequestParam(required = false) String name,
                                 @RequestParam(required = false) List<Long> fieldDefinitionIds,
                                 @RequestParam(required = false) String triggerSeverity,
                                 @RequestParam(required = false) Integer consecutiveReadings,
                                 @RequestParam(required = false) Integer clearAfterReadings,
                                 @RequestParam(required = false) Integer windowDays,
                                 @RequestParam(required = false) String priority,
                                 @RequestParam(required = false) String expectedAction,
                                 RedirectAttributes ra) {
        try {
            ruleService.create(new RuleForm(name, "ASSET_FIELDS", fieldDefinitionIds, triggerSeverity,
                    consecutiveReadings, clearAfterReadings, windowDays, priority, expectedAction, true),
                    assetId, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "قاعده آلارم این تجهیز ثبت شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        } catch (DataIntegrityViolationException e) {
            ra.addFlashAttribute("errorMessage", CONCURRENT_EDIT);
        }
        return "redirect:/alarm-rules/assets/" + assetId;
    }

    /**
     * Whether the asset's parameters that its own rules do not list still follow the class and
     * default rules. A radio pair, so the value is always sent.
     */
    @PostMapping("/alarm-rules/assets/{assetId}/mode")
    @PreAuthorize("hasAuthority('POST:/alarm-rules')")
    public String setAssetMode(@PathVariable Long assetId,
                               @RequestParam(required = false) String mode,
                               RedirectAttributes ra) {
        try {
            boolean ownOnly;
            if ("OWN_ONLY".equals(mode)) {
                ownOnly = true;
            } else if ("INHERIT".equals(mode)) {
                ownOnly = false;
            } else {
                throw new IllegalArgumentException("حالت قواعد این تجهیز را انتخاب کنید.");
            }
            ruleService.setOwnRulesOnly(assetId, ownOnly, SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", ownOnly
                    ? "از این پس فقط قواعد خود این تجهیز روی آن اجرا می‌شود."
                    : "از این پس قواعد کلاس و عمومی هم روی پارامترهای دیگر این تجهیز اجرا می‌شود.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/alarm-rules/assets/" + assetId;
    }

    private List<AssetRuleView> assetRuleViews(List<AlarmRule> assetRules) {
        if (assetRules.isEmpty()) {
            return List.of();
        }
        Set<Long> assetIds = assetRules.stream().map(AlarmRule::getAssetId).collect(Collectors.toSet());
        Map<Long, AssetEntry> assets = assetEntryRepository.findAllById(assetIds).stream()
                .collect(Collectors.toMap(AssetEntry::getId, a -> a, (a, b) -> a));
        Set<Long> fieldIds = assetRules.stream().flatMap(r -> r.getFieldDefinitionIds().stream())
                .collect(Collectors.toSet());
        Map<Long, String> labels = fieldDefinitionRepository.findAllById(fieldIds).stream()
                .collect(Collectors.toMap(FieldDefinition::getId,
                        f -> f.getLabel() != null ? f.getLabel() : f.getKey(), (a, b) -> a));
        List<AssetRuleView> views = new ArrayList<>();
        for (AlarmRule rule : assetRules) {
            AssetEntry asset = assets.get(rule.getAssetId());
            // A unit-scoped administrator does not see another unit's asset by name on this list.
            if (asset == null || (SecurityUtils.isUnitScopedOnly()
                    && assetAccessService.findReportable(asset.getId()).isEmpty())) {
                continue;
            }
            views.add(new AssetRuleView(rule, asset.getId(), assetLabel(asset),
                    rule.getFieldDefinitionIds().stream().map(id -> labels.getOrDefault(id, "#" + id)).toList()));
        }
        return views;
    }

    @PostMapping("/alarm-rules")
    @PreAuthorize("hasAuthority('POST:/alarm-rules')")
    public String create(@RequestParam(required = false) String name,
                         @RequestParam(required = false) String scope,
                         @RequestParam(required = false) List<Long> fieldDefinitionIds,
                         @RequestParam(required = false) String triggerSeverity,
                         @RequestParam(required = false) Integer consecutiveReadings,
                         @RequestParam(required = false) Integer clearAfterReadings,
                         @RequestParam(required = false) Integer windowDays,
                         @RequestParam(required = false) String priority,
                         @RequestParam(required = false) String expectedAction,
                         RedirectAttributes ra) {
        try {
            // Created switched on: a rule created switched off is a rule somebody will believe works.
            ruleService.create(new RuleForm(name, scope, fieldDefinitionIds, triggerSeverity,
                    consecutiveReadings, clearAfterReadings, windowDays, priority, expectedAction, true),
                    SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "قاعده آلارم ثبت شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        } catch (DataIntegrityViolationException e) {
            ra.addFlashAttribute("errorMessage", CONCURRENT_EDIT);
        }
        return "redirect:/alarm-rules";
    }

    /**
     * {@code active} is a checkbox with one name and one value ({@code true}). A browser sends
     * nothing for an unticked box, and this endpoint is only ever posted by the edit form, which
     * always renders the box — so «absent» can only mean «unticked», and reads as switched off.
     * No hidden field shares the name: two values under one name is the shape AGENTS.md #171
     * records breaking a checkbox.
     */
    @PostMapping("/alarm-rules/{id}")
    @PreAuthorize("hasAuthority('POST:/alarm-rules/{id}')")
    public String update(@PathVariable Long id,
                         @RequestParam(required = false) String name,
                         @RequestParam(required = false) List<Long> fieldDefinitionIds,
                         @RequestParam(required = false) String triggerSeverity,
                         @RequestParam(required = false) Integer consecutiveReadings,
                         @RequestParam(required = false) Integer clearAfterReadings,
                         @RequestParam(required = false) Integer windowDays,
                         @RequestParam(required = false) String priority,
                         @RequestParam(required = false) String expectedAction,
                         @RequestParam(required = false) String active,
                         RedirectAttributes ra) {
        // An asset rule is edited on its asset's page and goes back there.
        Long assetId = ruleService.assetIdOf(id);
        String back = assetId == null ? "/alarm-rules" : "/alarm-rules/assets/" + assetId;
        try {
            ruleService.update(id, new RuleForm(name, null, fieldDefinitionIds, triggerSeverity,
                    consecutiveReadings, clearAfterReadings, windowDays, priority, expectedAction,
                    "true".equals(active)), SecurityUtils.currentUserId());
            ra.addFlashAttribute("successMessage", "قاعده آلارم ذخیره شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:" + back + "?edit=" + id;
        } catch (DataIntegrityViolationException e) {
            ra.addFlashAttribute("errorMessage", CONCURRENT_EDIT);
            return "redirect:" + back + "?edit=" + id;
        }
        return "redirect:" + back;
    }

    @PostMapping("/alarm-rules/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/alarm-rules/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        Long assetId = ruleService.assetIdOf(id);
        try {
            ruleService.delete(id);
            ra.addFlashAttribute("successMessage", "قاعده آلارم حذف شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return assetId == null ? "redirect:/alarm-rules" : "redirect:/alarm-rules/assets/" + assetId;
    }

    /**
     * Assets the exception form may offer. The same reporting scope the save checks, so the
     * list cannot offer an asset the save would then refuse.
     */
    @GetMapping("/alarm-rules/options/assets")
    @PreAuthorize("hasAuthority('GET:/alarm-rules')")
    @ResponseBody
    public List<SelectOptionDto> assetOptions(@RequestParam(required = false) String q,
                                               @RequestParam(defaultValue = "30") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        return assetAccessService.findReportableAssets(q, PageRequest.of(0, safeLimit))
                .getContent().stream()
                .map(asset -> SelectOptionDto.of(String.valueOf(asset.getId()), assetLabel(asset)))
                .toList();
    }

    @PostMapping("/alarm-rules/{id}/exceptions")
    @PreAuthorize("hasAuthority('POST:/alarm-rules/{id}')")
    public String addException(@PathVariable Long id,
                               @RequestParam(required = false) Long assetId,
                               @RequestParam(required = false) Long fieldDefinitionId,
                               @RequestParam(required = false) Integer consecutiveReadings,
                               @RequestParam(required = false) Integer clearAfterReadings,
                               RedirectAttributes ra) {
        try {
            ruleService.addException(id, assetId, fieldDefinitionId, consecutiveReadings, clearAfterReadings);
            ra.addFlashAttribute("successMessage", "استثنای دارایی ثبت شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        } catch (DataIntegrityViolationException e) {
            ra.addFlashAttribute("errorMessage", "برای این دارایی و پارامتر قبلاً استثنا ثبت شده است.");
        }
        return "redirect:/alarm-rules?edit=" + id;
    }

    @PostMapping("/alarm-rules/{id}/exceptions/{exceptionId}/delete")
    @PreAuthorize("hasAuthority('POST:/alarm-rules/{id}')")
    public String removeException(@PathVariable Long id, @PathVariable Long exceptionId, RedirectAttributes ra) {
        try {
            ruleService.removeException(id, exceptionId);
            ra.addFlashAttribute("successMessage", "استثنای دارایی حذف شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/alarm-rules?edit=" + id;
    }

    private List<FieldOption> exceptionFields(AlarmRule editing, Map<Long, FieldOption> optionById) {
        if (editing == null) {
            return List.of();
        }
        if (editing.isDefaultRule()) {
            return optionById.values().stream()
                    .filter(option -> option.ownerRuleId() == null)
                    .filter(option -> AlarmRuleService.ALARMABLE_TYPES.contains(option.dataType()))
                    .toList();
        }
        return editing.getFieldDefinitionIds().stream()
                .map(optionById::get)
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    private Map<Long, List<ExceptionView>> exceptionsByRule(List<AlarmRule> rules, Map<Long, FieldOption> optionById) {
        List<AlarmRuleAssetException> exceptions = new ArrayList<>();
        for (AlarmRule rule : rules) {
            exceptions.addAll(ruleService.exceptionsOf(rule.getId()));
        }
        Set<Long> assetIds = exceptions.stream().map(AlarmRuleAssetException::getAssetId)
                .collect(Collectors.toSet());
        Map<Long, AssetEntry> assets = assetIds.isEmpty() ? Map.of()
                : assetEntryRepository.findAllById(assetIds).stream()
                        .collect(Collectors.toMap(AssetEntry::getId, asset -> asset, (a, b) -> a));
        Map<Long, List<ExceptionView>> byRule = new LinkedHashMap<>();
        for (AlarmRuleAssetException exception : exceptions) {
            FieldOption parameter = optionById.get(exception.getFieldDefinitionId());
            AssetEntry asset = assets.get(exception.getAssetId());
            String parameterLabel = parameter == null
                    ? "#" + exception.getFieldDefinitionId()
                    : parameter.classLabel() + " — " + parameter.label();
            byRule.computeIfAbsent(exception.getAlarmRuleId(), id -> new ArrayList<>())
                    .add(new ExceptionView(exception.getId(), exception.getAlarmRuleId(),
                            asset == null ? "#" + exception.getAssetId() : assetLabel(asset),
                            parameterLabel, exception.getConsecutiveReadings(),
                            exception.getClearAfterReadings()));
        }
        return byRule;
    }

    private static String assetLabel(AssetEntry asset) {
        String code = asset.getAssetCode() == null ? "" : asset.getAssetCode();
        String name = asset.getAssetName() == null ? "" : asset.getAssetName();
        if (code.isBlank()) {
            return name.isBlank() ? "#" + asset.getId() : name;
        }
        return name.isBlank() ? code : code + " — " + name;
    }

    private static FieldOption option(FieldDefinition field, Map<Long, AssetClass> classes,
                                      Map<Long, AlarmRule> owners) {
        String classLabel = classLabel(classes.get(field.getClassId()), field.getClassId());
        String label = field.getLabel() != null ? field.getLabel() : field.getKey();
        if (field.isDeleted()) {
            // Only reachable for a parameter a rule already lists: it may stay, never be added.
            label = label + " (غیرفعال)";
        }
        AlarmRule owner = owners.get(field.getId());
        return new FieldOption(field.getId(), classLabel, label, field.getKey(), field.getDataType(),
                owner == null ? null : owner.getId(), owner == null ? null : owner.getName(),
                (classLabel + " " + label + " " + field.getKey()));
    }

    private static List<FieldGroup> groups(List<FieldOption> options) {
        Map<String, List<FieldOption>> byClass = new LinkedHashMap<>();
        for (FieldOption o : options) {
            byClass.computeIfAbsent(o.classLabel(), k -> new ArrayList<>()).add(o);
        }
        List<FieldGroup> out = new ArrayList<>();
        byClass.forEach((label, list) -> out.add(new FieldGroup(label, list)));
        return out;
    }

    private static String classLabel(AssetClass assetClass, Long classId) {
        if (assetClass == null) {
            return classId == null ? "—" : "#" + classId;
        }
        return assetClass.getName();
    }
}
