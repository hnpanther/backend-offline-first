package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.ListExportSupport;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.domain.FieldDataTypes;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormField;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.FormAccessService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.InstructionBlockService;
import com.hnp.backendofflinefirst.service.LookupGrantService;
import com.hnp.backendofflinefirst.service.LookupListService;
import com.hnp.backendofflinefirst.service.MasterDataOptionsService;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * ADMIN panel for ad-hoc form definitions and their fields (V29 / carrier 3).
 * Field editor reuses {@code log-sheet-questions.html} — same DSL, different owner.
 */
@Controller
@RequestMapping("/forms")
@RequiredArgsConstructor
public class FormWebController {

    private final FormDefinitionService formDefinitionService;
    private final FormFieldService formFieldService;
    private final FormAccessService formAccessService;
    private final LookupGrantService lookupGrantService;
    private final LookupListService lookupListService;
    private final MasterDataOptionsService optionsService;
    private final AssetFieldQueryService assetFieldQueryService;
    private final AssetAccessService assetAccessService;
    private final com.hnp.backendofflinefirst.service.FormAssetCardService assetCards;
    private final InstructionBlockService instructionBlockService;
    private final ListExportSupport exportSupport;
    private final com.hnp.backendofflinefirst.service.outbound.OutboundActionService outboundActionService;
    private final com.hnp.backendofflinefirst.repository.OperationalUnitRepository unitRepository;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/forms')")
    public String list(@RequestParam(required = false) Long editId,
                       @RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var result = formDefinitionService.page(q, WebListSupport.pageable(page, pageSize));
        model.addAttribute("activePage", "forms");
        model.addAttribute("forms", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        if (editId != null) {
            FormDefinition edit = formDefinitionService.require(editId);
            model.addAttribute("editEntity", edit);
            model.addAttribute("editUnitIds", formDefinitionService.unitIds(editId));
            model.addAttribute("editUnitOptions",
                    optionsService.operationalUnitOptionsByIds(formDefinitionService.unitIds(editId)));
        }
        return "forms";
    }

    /**
     * «خروجی اکسل» of the form definitions (roadmap §67) — not their filings, which export from
     * «ارسال‌های فرم». The page's search and order, reusing {@code GET:/forms}.
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/forms')")
    public void export(@RequestParam(required = false) String q, HttpServletResponse response) throws IOException {
        exportSupport.write(response, "forms-export.xlsx", "forms", new String[]{
                "شناسه", "کد", "عنوان", "توضیح", "وضعیت", "ایجاد", "به‌روزرسانی"
        }, ListExportSupport.rows(formDefinitionService.page(q, exportSupport.newestFirst()), f -> new Object[]{
                f.getId(), f.getCode(), f.getTitle(), f.getDescription(), f.isActive() ? "فعال" : "غیرفعال",
                exportSupport.date(f.getCreatedAt()), exportSupport.date(f.getUpdatedAt())
        }));
    }

    /**
     * Searchable unit picker for create/edit — reuses {@code GET:/forms} (same pattern as
     * locations' {@code /locations/options/operational-units}).
     */
    @GetMapping("/options/operational-units")
    @PreAuthorize("hasAuthority('GET:/forms')")
    @ResponseBody
    public List<SelectOptionDto> operationalUnitOptions(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "30") int limit) {
        return optionsService.searchOperationalUnits(q, limit);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/forms')")
    public String create(@RequestParam String code,
                         @RequestParam String title,
                         @RequestParam(required = false) String description,
                         @RequestParam(required = false) List<Long> unitIds,
                         @RequestParam(name = "_active", required = false) String activeMarker,
                         @RequestParam(required = false) Boolean active,
                         RedirectAttributes ra) {
        boolean resolvedActive = activeMarker == null || Boolean.TRUE.equals(active);
        formDefinitionService.create(code, title, description, unitIds, resolvedActive);
        ra.addFlashAttribute("successMessage", "فرم میدانی ایجاد شد.");
        return "redirect:/forms";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/forms/{id}')")
    public String update(@PathVariable Long id,
                         @RequestParam(required = false) String code,
                         @RequestParam String title,
                         @RequestParam(required = false) String description,
                         @RequestParam(required = false) List<Long> unitIds,
                         @RequestParam(name = "_active", required = false) String activeMarker,
                         @RequestParam(required = false) Boolean active,
                         RedirectAttributes ra) {
        Boolean resolved = activeMarker == null ? null : Boolean.TRUE.equals(active);
        formDefinitionService.update(id, code, title, description, unitIds, resolved);
        ra.addFlashAttribute("successMessage", "فرم میدانی ذخیره شد.");
        return "redirect:/forms";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        formDefinitionService.delete(id);
        ra.addFlashAttribute("successMessage", "فرم میدانی حذف شد.");
        return "redirect:/forms";
    }

    /**
     * Lookup picker for panel «ثبت جدید» before a draft exists — gated by FILL, not DEFINE.
     */
    @GetMapping("/{id}/lookups/{listCode}")
    @PreAuthorize("hasAuthority('POST:/form-submissions/draft')")
    @ResponseBody
    public ResponseEntity<List<LookupListService.PickerItem>> searchLookupForNewFill(
            @PathVariable Long id,
            @PathVariable String listCode,
            @RequestParam(required = false) String q,
            @RequestParam(name = "parent", required = false) List<String> parentCodes) {
        FormDefinition form = formDefinitionService.require(id);
        if (!form.isActive()) {
            throw new AccessDeniedException("Form is not available for filling.");
        }
        Long userId = SecurityUtils.currentUserId();
        boolean fillable = formAccessService.fillableForms(userId).stream()
                .anyMatch(f -> Objects.equals(f.getId(), id));
        if (!fillable && SecurityUtils.isUnitScopedOnly()) {
            throw new AccessDeniedException("Form is not available for filling.");
        }
        if (!lookupGrantService.formDefinitionUsesList(id, listCode)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(lookupListService.searchForPicker(listCode, q == null ? "" : q, parentCodes));
    }

    /**
     * Asset picker for panel «ثبت جدید» before a draft exists. Same fill authority as the
     * lookup search beside it. Once a draft exists the fill page asks the submission instead,
     * so the frozen snapshot is what gets searched.
     */
    @GetMapping("/{id}/assets")
    @PreAuthorize("hasAuthority('POST:/form-submissions/draft')")
    @ResponseBody
    public ResponseEntity<List<AssetFieldQueryService.AssetHit>> searchAssetsForNewFill(
            @PathVariable Long id,
            @RequestParam String fieldKey,
            @RequestParam(required = false) String column,
            @RequestParam(required = false) String q) {
        FormDefinition form = formDefinitionService.require(id);
        if (!form.isActive()) {
            throw new org.springframework.security.access.AccessDeniedException("Form is not available for filling.");
        }
        Long userId = SecurityUtils.currentUserId();
        boolean fillable = formAccessService.fillableForms(userId).stream()
                .anyMatch(candidate -> Objects.equals(candidate.getId(), id));
        if (!fillable && SecurityUtils.isUnitScopedOnly()) {
            throw new org.springframework.security.access.AccessDeniedException("Form is not available for filling.");
        }
        FormField field = formFieldService.listForForm(id).stream()
                .filter(candidate -> fieldKey.equals(candidate.getKey()) && !candidate.isDeleted())
                .findFirst()
                .orElse(null);
        if (field == null) {
            return ResponseEntity.notFound().build();
        }
        var target = com.hnp.backendofflinefirst.domain.LineGroups.searchTarget(
                field.getDataType(), field.getValidation(), column);
        if (target == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(assetFieldQueryService.search(target.dataType(), target.validation(),
                        assetAccessService.visibleUnitIds(), q, AssetFieldQueryService.SEARCH_LIMIT));
    }

    /** Parameters of the asset a new filing's asset-parameter group is bound to. */
    @GetMapping("/{id}/line-parameters")
    @PreAuthorize("hasAuthority('POST:/form-submissions/draft')")
    @ResponseBody
    public ResponseEntity<List<AssetFieldQueryService.ClassParameter>> lineParametersForNewFill(
            @PathVariable Long id,
            @RequestParam String fieldKey,
            @RequestParam Long assetId) {
        FormDefinition form = formDefinitionService.require(id);
        if (!form.isActive()) {
            throw new org.springframework.security.access.AccessDeniedException("Form is not available for filling.");
        }
        Long userId = SecurityUtils.currentUserId();
        if (SecurityUtils.isUnitScopedOnly() && formAccessService.fillableForms(userId).stream()
                .noneMatch(candidate -> Objects.equals(candidate.getId(), id))) {
            throw new org.springframework.security.access.AccessDeniedException("Form is not available for filling.");
        }
        FormField group = formFieldService.listForForm(id).stream()
                .filter(candidate -> fieldKey.equals(candidate.getKey()) && !candidate.isDeleted())
                .findFirst()
                .orElse(null);
        if (group == null) {
            return ResponseEntity.notFound().build();
        }
        String assetKey = com.hnp.backendofflinefirst.domain.LineGroups.assetFieldKey(group.getValidation());
        FormField header = formFieldService.listForForm(id).stream()
                .filter(candidate -> assetKey != null && assetKey.equals(candidate.getKey()) && !candidate.isDeleted())
                .findFirst()
                .orElse(null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(assetFieldQueryService.parametersForLine(
                        group.getDataType(), group.getValidation(),
                        header == null ? null : new AssetFieldQueryService.HeaderField(
                                header.getDataType(), header.getValidation()),
                        assetId, assetAccessService.visibleUnitIds()));
    }

    // ── Fields (reuse log-sheet-questions.html) ───────────────────────────────

    @GetMapping("/{id}/fields")
    @PreAuthorize("hasAuthority('GET:/forms/{id}/fields')")
    public String fields(@PathVariable Long id,
                         @RequestParam(required = false) Long editId,
                         Model model) {
        FormDefinition form = formDefinitionService.require(id);
        model.addAttribute("activePage", "forms");
        model.addAttribute("fields", formFieldService.listForForm(id));
        model.addAttribute("canManage", true);
        model.addAttribute("questionsOwnerName", form.getTitle());
        model.addAttribute("formFieldBehaviour", true);
        // What only a form's field can do; the same editor serves the questions of a round.
        model.addAttribute("formOnlyFields", true);
        model.addAttribute("questionsTitle", "فیلدهای فرم میدانی");
        model.addAttribute("questionsBackPath", "/forms");
        model.addAttribute("questionsBackLabel", "فرم‌های میدانی");
        model.addAttribute("questionsBasePath", "/forms/" + id + "/fields");
        model.addAttribute("questionsScopeNote",
                "نسخهٔ فیلدها در اولین ذخیرهٔ پیش‌نویس روی همان ارسال قفل می‌شود؛ "
                        + "ویرایش بعدی این فهرست، ارسال‌های قبلی یا پیش‌نویس‌های باز را عوض نمی‌کند.");
        model.addAttribute("instructionEditor", true);
        List<com.hnp.backendofflinefirst.entity.InstructionBlock> formTexts = instructionBlockService.activeForForm(id);
        model.addAttribute("instructionBlocks", formTexts);
        InstructionBlockEditor.putPlacement(model, formFieldService.listForForm(id).stream()
                .filter(f -> !f.isDeleted())
                .map(f -> com.hnp.backendofflinefirst.domain.FormLayout.Anchor.of(f.getOrder(), f.getLabel()))
                .toList(), List.of(), formTexts);
        if (editId != null) {
            model.addAttribute("editField",
                    formFieldService.listForForm(id).stream()
                            .filter(f -> f.getId().equals(editId))
                            .findFirst()
                            .orElse(null));
        }
        Object editField = model.getAttribute("editField");
        String currentType = editField instanceof com.hnp.backendofflinefirst.entity.FormField field
                ? field.getDataType() : null;
        model.addAttribute("dataTypes", FieldDataTypes.formLabelsIncluding(currentType));
        model.addAttribute("lookupLists", lookupListService.findAllForPicker());
        addMaintenanceNeedMapping(model, form);
        addReviewSettings(model, form);
        return "log-sheet-questions";
    }

    /**
     * Which fields raise a maintenance need (V58). Saving reuses {@code POST:/forms/{id}}: it edits
     * the form definition, as the definition's own save does (security.md §4).
     */
    @PostMapping("/{id}/maintenance-need-mapping")
    @PreAuthorize("hasAuthority('POST:/forms/{id}')")
    public String saveMaintenanceNeedMapping(@PathVariable Long id,
                                             @RequestParam(required = false) String assetField,
                                             @RequestParam(required = false) String typeField,
                                             @RequestParam(required = false) String priorityField,
                                             @RequestParam(required = false) String descriptionField,
                                             @RequestParam(required = false) String destination,
                                             @RequestParam(required = false) String unitField,
                                             @RequestParam(required = false) String photoField,
                                             RedirectAttributes ra) {
        try {
            FormDefinition saved = formDefinitionService.saveMaintenanceNeedMapping(id, assetField, typeField,
                    priorityField, descriptionField, destination, unitField, photoField, formFieldService.activeDefinitions(id));
            ra.addFlashAttribute("successMessage", saved.getMaintenanceNeedMapping() == null
                    ? "ثبت نیاز نگهداری برای این فرم خاموش شد."
                    : "تنظیم ثبت نیاز نگهداری ذخیره شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/forms/" + id + "/fields";
    }

    /**
     * The approval policy and the lookup-by-number profile (V74). Saving reuses
     * {@code POST:/forms/{id}}: it edits the form definition (security.md §4).
     */
    @PostMapping("/{id}/review-settings")
    @PreAuthorize("hasAuthority('POST:/forms/{id}')")
    public String saveReviewSettings(@PathVariable Long id,
                                     @RequestParam(required = false) String approvalPolicy,
                                     @RequestParam(required = false) String verificationEnabled,
                                     @RequestParam(required = false) String numberMode,
                                     @RequestParam(required = false) String numberField,
                                     @RequestParam(required = false) String validFromField,
                                     @RequestParam(required = false) String validUntilField,
                                     @RequestParam(required = false) List<String> methods,
                                     @RequestParam(required = false) List<String> displayFields,
                                     @RequestParam(required = false) String afterExpiry,
                                     @RequestParam(required = false) List<Long> verifierUnitIds,
                                     @RequestParam(required = false) String tabletFiling,
                                     @RequestParam(required = false) String filerMayApprove,
                                     @RequestParam(required = false) String followUpUnitField,
                                     @org.springframework.web.bind.annotation.ModelAttribute("stageEditor")
                                     com.hnp.backendofflinefirst.domain.VerificationStage.Editor stageEditor,
                                     RedirectAttributes ra) {
        try {
            FormDefinition saved = formDefinitionService.saveReviewSettings(id, approvalPolicy,
                    "on".equals(verificationEnabled) || "true".equals(verificationEnabled),
                    numberMode, numberField, validFromField, validUntilField, methods, displayFields,
                    com.hnp.backendofflinefirst.domain.VerificationStage.build(stageEditor.getStages()),
                    afterExpiry, verifierUnitIds, formFieldService.activeDefinitions(id),
                    choice(tabletFiling), choice(filerMayApprove));
            if (followUpUnitField != null) {
                formDefinitionService.saveFollowUpUnitField(id, followUpUnitField, formFieldService.activeDefinitions(id));
            }
            ra.addFlashAttribute("successMessage", saved.getVerificationProfile() == null
                    ? "سیاست تأیید فرم ذخیره شد."
                    : saved.isTabletFilingAllowed()
                    ? "سیاست تأیید و تنظیم استعلام با شماره ذخیره شد."
                    : "سیاست تأیید و تنظیم استعلام با شماره ذخیره شد. این فرم فقط از پنل ثبت می‌شود.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/forms/" + id + "/fields";
    }

    /** A radio of the card: {@code "true"} / {@code "false"}, or {@code null} to keep what is stored. */
    private static Boolean choice(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return "true".equals(raw) || "on".equals(raw);
    }

    private void addReviewSettings(Model model, FormDefinition form) {
        List<com.hnp.backendofflinefirst.entity.FieldDefinition> live = formFieldService.activeDefinitions(form.getId());
        var profile = com.hnp.backendofflinefirst.domain.FormVerificationProfile.parse(form.getVerificationProfile());
        model.addAttribute("reviewSettingsEditor", true);
        model.addAttribute("reviewFormId", form.getId());
        model.addAttribute("reviewPolicy", com.hnp.backendofflinefirst.domain.FormApprovalPolicy.of(form.getApprovalPolicy()).name());
        model.addAttribute("reviewTabletFiling", form.isTabletFilingAllowed());
        model.addAttribute("reviewFilerMayApprove", form.isApprovalByFilerAllowed());
        model.addAttribute("reviewFollowUpField", form.getFollowUpUnitField());
        model.addAttribute("reviewUnitFields", ofTypes(live, java.util.Set.of(com.hnp.backendofflinefirst.domain.UnitValues.TYPE)));
        model.addAttribute("reviewPolicies", com.hnp.backendofflinefirst.domain.FormApprovalPolicy.values());
        model.addAttribute("verificationProfile", profile);
        model.addAttribute("verificationNumberFields", ofTypes(live,
                com.hnp.backendofflinefirst.domain.FormVerificationProfile.NUMBER_FIELD_TYPES));
        model.addAttribute("verificationDateFields", ofTypes(live,
                java.util.Set.of(com.hnp.backendofflinefirst.domain.DateTimeValues.TYPE_VALUE)));
        List<com.hnp.backendofflinefirst.entity.FieldDefinition> displayable = ofTypes(live,
                com.hnp.backendofflinefirst.domain.FormVerificationProfile.DISPLAY_FIELD_TYPES);
        model.addAttribute("verificationDisplayableFields", displayable);
        // A new profile shows every displayable answer and records «استفاده شد»; the administrator narrows.
        java.util.Set<String> shown = new java.util.HashSet<>();
        if (profile != null) {
            profile.displayFields().forEach(k -> shown.add(k.toLowerCase(java.util.Locale.ROOT)));
        } else {
            displayable.forEach(f -> shown.add(f.getKey().toLowerCase(java.util.Locale.ROOT)));
        }
        model.addAttribute("verificationShownKeys", shown);
        model.addAttribute("verificationStageSlots", stageSlots(profile));
        model.addAttribute("verificationStageTypes", com.hnp.backendofflinefirst.domain.VerificationStage.FIELD_TYPES);
        model.addAttribute("verificationLookupLists", model.containsAttribute("lookupLists")
                ? model.getAttribute("lookupLists") : lookupListService.findAllForPicker());
        model.addAttribute("verificationMethods", com.hnp.backendofflinefirst.domain.VerificationMethod.values());
        model.addAttribute("verificationUnits", unitRepository.findAllByOrderByIdDesc().stream()
                .sorted(java.util.Comparator.comparing(u -> u.getCode() == null ? "" : u.getCode()))
                .toList());
    }

    /** A stage slot of the editor: its stage (null for an empty slot) and its field rows. */
    public record StageSlot(int index, com.hnp.backendofflinefirst.domain.VerificationStage stage,
                            List<FieldSlot> fields) {
        public boolean filled() {
            return stage != null;
        }
    }

    /** A field row: its field (null for an empty row). */
    public record FieldSlot(int index, com.hnp.backendofflinefirst.domain.VerificationStage.StageField field) {
        public String optionsText() {
            return field == null ? "" : String.join("\n", field.options());
        }

        /** One limit of a number field as the box shows it; null for none. {@code range} is its stored key. */
        public String bound(String range, boolean max) {
            Double value = field == null ? null : max
                    ? com.hnp.backendofflinefirst.domain.FieldValidationSupport.rangeMax(field.validation(), range)
                    : com.hnp.backendofflinefirst.domain.FieldValidationSupport.rangeMin(field.validation(), range);
            return value == null ? null : com.hnp.backendofflinefirst.domain.FieldValidationSupport.formatLimit(value);
        }

        public boolean limited() {
            return field != null && !field.validation().isEmpty();
        }
    }

    /**
     * The stages as editable slots: each defined stage with its fields and three empty rows, and
     * two empty stages after them — all within the ceilings. No script: an empty slot is how a stage
     * or a field is added, and emptying a title is how one is removed.
     */
    static List<StageSlot> stageSlots(com.hnp.backendofflinefirst.domain.FormVerificationProfile profile) {
        List<com.hnp.backendofflinefirst.domain.VerificationStage> stages = profile == null
                ? List.of(com.hnp.backendofflinefirst.domain.VerificationStage.simple("استفاده شد"))
                : profile.stages();
        int max = com.hnp.backendofflinefirst.domain.VerificationStage.MAX_STAGES;
        int maxFields = com.hnp.backendofflinefirst.domain.VerificationStage.MAX_FIELDS;
        List<StageSlot> slots = new java.util.ArrayList<>();
        int total = Math.min(max, stages.size() + 2);
        for (int i = 0; i < total; i++) {
            var stage = i < stages.size() ? stages.get(i) : null;
            List<FieldSlot> rows = new java.util.ArrayList<>();
            int defined = stage == null ? 0 : stage.fields().size();
            int rowCount = Math.min(maxFields, defined + 3);
            for (int j = 0; j < rowCount; j++) {
                rows.add(new FieldSlot(j, j < defined ? stage.fields().get(j) : null));
            }
            slots.add(new StageSlot(i, stage, rows));
        }
        return slots;
    }

    private void addMaintenanceNeedMapping(Model model, FormDefinition form) {
        List<com.hnp.backendofflinefirst.entity.FieldDefinition> live = formFieldService.activeDefinitions(form.getId());
        model.addAttribute("needMappingEditor", true);
        model.addAttribute("needMappingFormId", form.getId());
        model.addAttribute("needMapping",
                com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping.parse(form.getMaintenanceNeedMapping()));
        model.addAttribute("needAssetFields", ofTypes(live, java.util.Set.of(com.hnp.backendofflinefirst.domain.AssetValues.TYPE)));
        model.addAttribute("needTypeFields", ofTypes(live, com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping.TYPE_FIELD_TYPES));
        model.addAttribute("needPriorityFields", ofTypes(live, com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping.PRIORITY_FIELD_TYPES));
        model.addAttribute("needDescriptionFields", ofTypes(live, com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping.DESCRIPTION_FIELD_TYPES));
        model.addAttribute("needDestinations", com.hnp.backendofflinefirst.domain.NeedDestination.values());
        model.addAttribute("needUnitFields", ofTypes(live, java.util.Set.of(com.hnp.backendofflinefirst.domain.UnitValues.TYPE)));
        model.addAttribute("needPhotoFields", ofTypes(live, java.util.Set.of("image")));
    }

    private static List<com.hnp.backendofflinefirst.entity.FieldDefinition> ofTypes(
            List<com.hnp.backendofflinefirst.entity.FieldDefinition> fields, java.util.Set<String> types) {
        return fields.stream().filter(field -> types.contains(field.getDataType())).toList();
    }

    @PostMapping("/{id}/fields")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/fields')")
    public String addField(@PathVariable Long id,
                           @ModelAttribute FormField form,
                           @RequestParam(required = false) String selectOptions,
                           @RequestParam(required = false) Double warningMin,
                           @RequestParam(required = false) Double warningMax,
                           @RequestParam(required = false) Double dangerMin,
                           @RequestParam(required = false) Double dangerMax,
                           @RequestParam(required = false) Double rateMaxDelta,
                           @RequestParam(required = false) String warningOptions,
                           @RequestParam(required = false) String dangerOptions,
                           @RequestParam(name = "scanSources", required = false) List<String> scanSources,
                           @RequestParam(name = "scanManual", required = false) Boolean scanManualChecked,
                           @RequestParam(name = "_scanManual", required = false) String scanManualMarker,
                           @RequestParam(name = "allowCustom", required = false) Boolean allowCustomChecked,
                           @RequestParam(name = "_allowCustom", required = false) String allowCustomMarker,
                           @RequestParam(required = false) String signatureScope,
                           @RequestParam(required = false) Double entryMin,
                           @RequestParam(required = false) Double entryMax,
                           @RequestParam(name = "integerOnly", required = false) Boolean integerOnlyChecked,
                           @RequestParam(name = "_integerOnly", required = false) String integerOnlyMarker,
                           @RequestParam(required = false) String lookupList,
                           @RequestParam(name = "lookupAcceptsUnlistedCode", required = false) Boolean lookupAcceptsCodeChecked,
                           @RequestParam(name = "_lookupAcceptsUnlistedCode", required = false) String lookupAcceptsCodeMarker,
                           @RequestParam(name = "lookupFilterByParent", required = false) Boolean lookupFilterChecked,
                           @RequestParam(name = "_lookupFilterByParent", required = false) String lookupFilterMarker,
                           @RequestParam(required = false) String dateTimeMin,
                           @RequestParam(required = false) String dateTimeMax,
                           @RequestParam(required = false) Integer dateTimeMinutesBefore,
                           @RequestParam(required = false) Integer dateTimeMinutesAfter,
                           @RequestParam(name = "lookupCapture", required = false) String lookupCapture,
                           @RequestParam(name = "assetCapture", required = false) String assetCapture,
                           @RequestParam(name = "assetCoverage", required = false) String assetCoverage,
                           @RequestParam(name = "assetIncludeDefinitions", required = false) Boolean includeDefinitionsChecked,
                           @RequestParam(name = "_assetIncludeDefinitions", required = false) String includeDefinitionsMarker,
                           @RequestParam(name = "onlineAssetSearchAll", required = false) Boolean onlineSearchAllChecked,
                           @RequestParam(name = "_onlineAssetSearchAll", required = false) String onlineSearchAllMarker,
                           @RequestParam(name = "lineKind", required = false) String lineKind,
                           @RequestParam(name = "lineAssetFieldKey", required = false) String lineAssetFieldKey,
                           @RequestParam(name = "lineMinRows", required = false) Integer lineMinRows,
                           @RequestParam(name = "lineMaxRows", required = false) Integer lineMaxRows,
                           @RequestParam(name = "lineColumnsJson", required = false) String lineColumnsJson,
                           // Roadmap §64: a calculated field's formula — see CalculatedFieldForm.
                           CalculationInput calculation,
                           DependencyInput dependency,
                              FormFieldInput formOnly,
                           RedirectAttributes ra) {
        if (!FieldDataTypes.isValidFormType(form.getDataType())) {
            ra.addFlashAttribute("errorMessage", FaMessages.fieldDefinitionInvalidDataType(form.getDataType()));
            return "redirect:/forms/" + id + "/fields";
        }
        try {
            Map<String, Object> validation = fieldValidation(id, form, selectOptions, warningMin, warningMax,
                    dangerMin, dangerMax, warningOptions, dangerOptions, scanSources, scanManualChecked,
                    scanManualMarker, allowCustomChecked, allowCustomMarker, signatureScope, entryMin, entryMax,
                    integerOnlyChecked, integerOnlyMarker, lookupList, lookupAcceptsCodeChecked,
                    lookupAcceptsCodeMarker, lookupFilterChecked, lookupFilterMarker, dateTimeMin, dateTimeMax,
                    dateTimeMinutesBefore, dateTimeMinutesAfter, rateMaxDelta, lookupCapture, assetCapture, assetCoverage,
                    includeDefinitionsChecked, includeDefinitionsMarker, onlineSearchAllChecked,
                    onlineSearchAllMarker, lineKind, lineAssetFieldKey,
                    lineMinRows, lineMaxRows, lineColumnsJson);
            validation = formOnly.apply(form.getDataType(), validation);
            String key = form.getKey() == null ? null : form.getKey().trim();
            validation = FieldRules.apply(
                    CalculatedFieldGuard.Field.posted(null, key, form.getLabel(), form.getDataType(), validation), form.isRequired(),
                    validation, calculation, dependency, CalculatedFieldGuard.ofFormFields(formFieldService.listForForm(id)));
            formFieldService.create(id, form.getKey(), form.getLabel(), form.getDataType(),
                    form.getUnit(), form.isRequired(), validation, form.getOrder(), form.getHelpText());
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", com.hnp.backendofflinefirst.ui.ErrorTranslator.toFa(ex.getMessage()));
            return "redirect:/forms/" + id + "/fields";
        }
        ra.addFlashAttribute("successMessage", "فیلد فرم افزوده شد.");
        return "redirect:/forms/" + id + "/fields";
    }

    @PostMapping("/{id}/fields/{fieldId}")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/fields/{fieldId}')")
    public String updateField(@PathVariable Long id,
                              @PathVariable Long fieldId,
                              @ModelAttribute FormField form,
                              @RequestParam(required = false) String selectOptions,
                              @RequestParam(required = false) Double warningMin,
                              @RequestParam(required = false) Double warningMax,
                              @RequestParam(required = false) Double dangerMin,
                              @RequestParam(required = false) Double dangerMax,
                           @RequestParam(required = false) Double rateMaxDelta,
                              @RequestParam(required = false) String warningOptions,
                              @RequestParam(required = false) String dangerOptions,
                              @RequestParam(name = "scanSources", required = false) List<String> scanSources,
                              @RequestParam(name = "scanManual", required = false) Boolean scanManualChecked,
                              @RequestParam(name = "_scanManual", required = false) String scanManualMarker,
                              @RequestParam(name = "allowCustom", required = false) Boolean allowCustomChecked,
                              @RequestParam(name = "_allowCustom", required = false) String allowCustomMarker,
                              @RequestParam(required = false) String signatureScope,
                              @RequestParam(required = false) Double entryMin,
                              @RequestParam(required = false) Double entryMax,
                              @RequestParam(name = "integerOnly", required = false) Boolean integerOnlyChecked,
                              @RequestParam(name = "_integerOnly", required = false) String integerOnlyMarker,
                              @RequestParam(required = false) String lookupList,
                              @RequestParam(name = "lookupAcceptsUnlistedCode", required = false) Boolean lookupAcceptsCodeChecked,
                              @RequestParam(name = "_lookupAcceptsUnlistedCode", required = false) String lookupAcceptsCodeMarker,
                              @RequestParam(name = "lookupFilterByParent", required = false) Boolean lookupFilterChecked,
                              @RequestParam(name = "_lookupFilterByParent", required = false) String lookupFilterMarker,
                              @RequestParam(required = false) String dateTimeMin,
                              @RequestParam(required = false) String dateTimeMax,
                              @RequestParam(required = false) Integer dateTimeMinutesBefore,
                              @RequestParam(required = false) Integer dateTimeMinutesAfter,
                              @RequestParam(name = "lookupCapture", required = false) String lookupCapture,
                              @RequestParam(name = "assetCapture", required = false) String assetCapture,
                              @RequestParam(name = "assetCoverage", required = false) String assetCoverage,
                              @RequestParam(name = "assetIncludeDefinitions", required = false) Boolean includeDefinitionsChecked,
                              @RequestParam(name = "_assetIncludeDefinitions", required = false) String includeDefinitionsMarker,
                              @RequestParam(name = "onlineAssetSearchAll", required = false) Boolean onlineSearchAllChecked,
                              @RequestParam(name = "_onlineAssetSearchAll", required = false) String onlineSearchAllMarker,
                              @RequestParam(name = "lineKind", required = false) String lineKind,
                              @RequestParam(name = "lineAssetFieldKey", required = false) String lineAssetFieldKey,
                              @RequestParam(name = "lineMinRows", required = false) Integer lineMinRows,
                              @RequestParam(name = "lineMaxRows", required = false) Integer lineMaxRows,
                              @RequestParam(name = "lineColumnsJson", required = false) String lineColumnsJson,
                              CalculationInput calculation,
                              DependencyInput dependency,
                              FormFieldInput formOnly,
                              RedirectAttributes ra) {
        if (!FieldDataTypes.isValidFormType(form.getDataType())) {
            ra.addFlashAttribute("errorMessage", FaMessages.fieldDefinitionInvalidDataType(form.getDataType()));
            return "redirect:/forms/" + id + "/fields";
        }
        try {
            Map<String, Object> validation = fieldValidation(id, form, selectOptions, warningMin, warningMax,
                    dangerMin, dangerMax, warningOptions, dangerOptions, scanSources, scanManualChecked,
                    scanManualMarker, allowCustomChecked, allowCustomMarker, signatureScope, entryMin, entryMax,
                    integerOnlyChecked, integerOnlyMarker, lookupList, lookupAcceptsCodeChecked,
                    lookupAcceptsCodeMarker, lookupFilterChecked, lookupFilterMarker, dateTimeMin, dateTimeMax,
                    dateTimeMinutesBefore, dateTimeMinutesAfter, rateMaxDelta, lookupCapture, assetCapture, assetCoverage,
                    includeDefinitionsChecked, includeDefinitionsMarker, onlineSearchAllChecked,
                    onlineSearchAllMarker, lineKind, lineAssetFieldKey,
                    lineMinRows, lineMaxRows, lineColumnsJson);
            validation = formOnly.apply(form.getDataType(), validation);
            String key = form.getKey() == null ? null : form.getKey().trim();
            List<CalculatedFieldGuard.Field> siblings = CalculatedFieldGuard.ofFormFields(formFieldService.listForForm(id));
            CalculatedFieldGuard.Field posted = CalculatedFieldGuard.Field.posted(fieldId, key, form.getLabel(), form.getDataType(), validation);
            validation = FieldRules.apply(posted, form.isRequired(), validation, calculation, dependency, siblings);
            CalculatedFieldGuard.Field before = CalculatedFieldGuard.byId(siblings, fieldId);
            FieldRules.requireStillServes(before, posted, siblings);
            if (before != null && !before.key().equalsIgnoreCase(key)) {
                outboundActionService.requireFormFieldUnused(id, before.key(), before.label());
            }
            formFieldService.update(id, fieldId, form.getKey(), form.getLabel(), form.getDataType(),
                    form.getUnit(), form.isRequired(), validation, form.getOrder(), form.getHelpText());
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", com.hnp.backendofflinefirst.ui.ErrorTranslator.toFa(ex.getMessage()));
            return "redirect:/forms/" + id + "/fields";
        }
        ra.addFlashAttribute("successMessage", "فیلد فرم ذخیره شد.");
        return "redirect:/forms/" + id + "/fields";
    }

    @PostMapping("/{id}/fields/{fieldId}/state")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/fields/{fieldId}/state')")
    public String setState(@PathVariable Long id,
                           @PathVariable Long fieldId,
                           @RequestParam boolean disabled,
                           RedirectAttributes ra) {
        if (disabled) {
            // Roadmap §64: not while a calculated or a dependent field of this form reads it.
            List<CalculatedFieldGuard.Field> fields = CalculatedFieldGuard.ofFormFields(formFieldService.listForForm(id));
            requireUnused(id, CalculatedFieldGuard.byId(fields, fieldId), fields);
        }
        formFieldService.setDeleted(id, fieldId, disabled);
        ra.addFlashAttribute("successMessage", disabled ? "فیلد غیرفعال شد." : "فیلد فعال شد.");
        return "redirect:/forms/" + id + "/fields";
    }

    @PostMapping("/{id}/fields/{fieldId}/delete")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/fields/{fieldId}/delete')")
    public String deleteField(@PathVariable Long id,
                              @PathVariable Long fieldId,
                              RedirectAttributes ra) {
        List<CalculatedFieldGuard.Field> fields = CalculatedFieldGuard.ofFormFields(formFieldService.listForForm(id));
        requireUnused(id, CalculatedFieldGuard.byId(fields, fieldId), fields);
        formFieldService.hardDelete(id, fieldId);
        ra.addFlashAttribute("successMessage", "فیلد حذف شد.");
        return "redirect:/forms/" + id + "/fields";
    }

    /** What is known about the equipment just chosen in a filing of this form, as a page fragment (V92). */
    @GetMapping("/{id}/asset-card")
    @PreAuthorize("hasAuthority('GET:/forms/{id}/asset-card')")
    public String assetCard(@PathVariable Long id, @RequestParam String fieldKey, @RequestParam Long assetId,
                            jakarta.servlet.http.HttpServletResponse response, Model model) {
        formAccessService.requireFillableForm(SecurityUtils.currentUserId(), id);
        try {
            model.addAttribute("shown", assetCards.card(id, fieldKey, assetId, true));
        } catch (org.springframework.security.access.AccessDeniedException e) {
            // Nothing to show for this field or this equipment: an empty place, not an error page inside the form.
            model.addAttribute("shown", null);
        }
        model.addAttribute("assetId", assetId);
        response.setHeader("Cache-Control", "no-store");
        return "fragments/asset-card :: onForm";
    }

    private void requireUnused(Long formId, CalculatedFieldGuard.Field field, List<CalculatedFieldGuard.Field> fields) {
        FieldRules.requireUnused(field, fields);
        if (field != null) {
            outboundActionService.requireFormFieldUnused(formId, field.key(), field.label());
        }
    }

    /** A read-only text is part of editing the form's fields. Same authority, no new permission. */
    @PostMapping("/{id}/fields/instructions")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/fields')")
    public String addInstruction(@PathVariable Long id,
                                 @RequestParam String body,
                                 @RequestParam(required = false) String order,
                                 RedirectAttributes ra) {
        try {
            instructionBlockService.add(id, body, instructionOrder(order));
            ra.addFlashAttribute("successMessage", "متن فقط‌خواندنی اضافه شد.");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
        }
        return "redirect:/forms/" + id + "/fields";
    }

    @PostMapping("/{id}/fields/instructions/{blockId}")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/fields')")
    public String updateInstruction(@PathVariable Long id,
                                    @PathVariable Long blockId,
                                    @RequestParam String body,
                                    @RequestParam(required = false) String order,
                                    RedirectAttributes ra) {
        try {
            instructionBlockService.update(id, blockId, body, instructionOrder(order));
            ra.addFlashAttribute("successMessage", "متن فقط‌خواندنی ذخیره شد.");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
        }
        return "redirect:/forms/" + id + "/fields";
    }

    @PostMapping("/{id}/fields/instructions/{blockId}/retire")
    @PreAuthorize("hasAuthority('POST:/forms/{id}/fields')")
    public String retireInstruction(@PathVariable Long id,
                                    @PathVariable Long blockId,
                                    RedirectAttributes ra) {
        try {
            instructionBlockService.retire(id, blockId);
            ra.addFlashAttribute("successMessage", "متن فقط‌خواندنی برداشته شد.");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
        }
        return "redirect:/forms/" + id + "/fields";
    }

    /** A blank order means «after the last text». A non-number is refused before anything is stored. */
    private static Integer instructionOrder(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Instruction order is not a number.");
        }
    }

    private Map<String, Object> fieldValidation(Long formId, FormField form, String selectOptions,
                                                Double warningMin, Double warningMax, Double dangerMin,
                                                Double dangerMax, String warningOptions, String dangerOptions,
                                                List<String> scanSources, Boolean scanManualChecked,
                                                String scanManualMarker, Boolean allowCustomChecked,
                                                String allowCustomMarker, String signatureScope,
                                                Double entryMin, Double entryMax, Boolean integerOnlyChecked,
                                                String integerOnlyMarker, String lookupList,
                                                Boolean lookupAcceptsCodeChecked, String lookupAcceptsCodeMarker,
                                                Boolean lookupFilterChecked, String lookupFilterMarker,
                                                String dateTimeMin, String dateTimeMax,
                                                Integer dateTimeMinutesBefore, Integer dateTimeMinutesAfter,
                                                Double rateMaxDelta,
                                                String lookupCapture, String assetCapture, String assetCoverage,
                                                Boolean includeDefinitionsChecked, String includeDefinitionsMarker,
                                                Boolean onlineSearchAllChecked, String onlineSearchAllMarker,
                                                String lineKind, String lineAssetFieldKey, Integer lineMinRows,
                                                Integer lineMaxRows, String lineColumnsJson) {
        if (com.hnp.backendofflinefirst.domain.LineGroups.isLines(form.getDataType())) {
            return lineGroupValidation(formId, lineKind, lineAssetFieldKey, lineMinRows, lineMaxRows, lineColumnsJson);
        }
        Map<String, Object> validation = FieldValidationSupport.build(
                form.getDataType(), selectOptions, warningMin, warningMax, dangerMin, dangerMax,
                warningOptions, dangerOptions, scanSources,
                FieldValidationSupport.scanManualFromForm(scanManualMarker, scanManualChecked),
                null,
                FieldEditorBehaviour.of(lookupListService, form.getDataType(),
                        allowCustomMarker, allowCustomChecked, signatureScope,
                        entryMin, entryMax, integerOnlyMarker, integerOnlyChecked, lookupList,
                        lookupAcceptsCodeMarker, lookupAcceptsCodeChecked,
                        lookupFilterMarker, lookupFilterChecked,
                        dateTimeMin, dateTimeMax, dateTimeMinutesBefore, dateTimeMinutesAfter, rateMaxDelta));
        // build answers null when it stored nothing, which is every asset field without a scan
        // source. The capture controls still belong on it: dropping them turned an author's
        // «online and offline» into online-only, and lost the coverage and the plant-wide tick.
        Map<String, Object> withCapture = validation == null ? new java.util.LinkedHashMap<>() : validation;
        FieldCaptureSupport.apply(withCapture, form.getDataType(), lookupCapture, assetCapture,
                assetCoverage, includeDefinitionsMarker, includeDefinitionsChecked);
        FieldCaptureSupport.applyOnlineSearchScope(withCapture, form.getDataType(),
                onlineSearchAllMarker, onlineSearchAllChecked);
        return withCapture.isEmpty() ? null : withCapture;
    }

    private Map<String, Object> lineGroupValidation(Long formId, String lineKind, String lineAssetFieldKey,
                                                    Integer lineMinRows, Integer lineMaxRows,
                                                    String lineColumnsJson) {
        List<Map<String, Object>> raw = List.of();
        if (lineColumnsJson != null && !lineColumnsJson.isBlank()) {
            try {
                raw = new com.fasterxml.jackson.databind.ObjectMapper().readValue(
                        lineColumnsJson, new com.fasterxml.jackson.core.type.TypeReference<>() {});
            } catch (java.io.IOException ex) {
                throw new IllegalArgumentException("A line group needs at least one column.");
            }
        }
        Map<String, Object> validation = com.hnp.backendofflinefirst.domain.LineGroups.definition(
                lineKind, lineAssetFieldKey, lineMinRows == null ? 0 : lineMinRows,
                lineMaxRows == null ? 20 : lineMaxRows, raw);
        for (com.hnp.backendofflinefirst.domain.LineGroups.Column column
                : com.hnp.backendofflinefirst.domain.LineGroups.columns(validation)) {
            if (com.hnp.backendofflinefirst.domain.LookupValues.isLookupField(column.dataType())) {
                lookupListService.listCodeForField(column.dataType(),
                        FieldValidationSupport.lookupList(column.validation()));
            }
        }
        if (com.hnp.backendofflinefirst.domain.LineGroups.isAssetParameters(validation)) {
            String assetKey = com.hnp.backendofflinefirst.domain.LineGroups.assetFieldKey(validation);
            FormField header = formFieldService.listForForm(formId).stream()
                    .filter(candidate -> assetKey.equals(candidate.getKey()) && !candidate.isDeleted())
                    .findFirst()
                    .orElse(null);
            if (header == null || !com.hnp.backendofflinefirst.domain.AssetValues.isAssetField(header.getDataType())) {
                throw new IllegalArgumentException("Asset-parameter lines need the header asset field: " + assetKey);
            }
        }
        return validation;
    }
}
