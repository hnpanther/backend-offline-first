package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.FieldDataTypes;
import com.hnp.backendofflinefirst.domain.FieldGateOperators;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.AssetClass;
import java.util.Set;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.dto.ImportResult;
import com.hnp.backendofflinefirst.service.ExcelExportService;
import com.hnp.backendofflinefirst.service.ExcelImportService;
import com.hnp.backendofflinefirst.service.MasterDataUniquenessValidator;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.ui.ImportWebSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.service.ReferenceDocumentLinkCleaner;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/asset-classes")
@RequiredArgsConstructor
public class AssetClassWebController {

    private final AssetClassRepository assetClassRepository;
    private final ReferenceDocumentLinkCleaner referenceDocumentLinkCleaner;
    private final com.hnp.backendofflinefirst.service.LookupListService lookupListService;
    private final FieldDefinitionRepository fieldDefinitionRepository;
    private final ExcelExportService excelExportService;
    private final ExcelImportService excelImportService;
    private final MasterDataUniquenessValidator uniquenessValidator;
    private final com.hnp.backendofflinefirst.service.InstructionBlockService instructionBlockService;
    private final InstructionBlockEditor instructionBlockEditor;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/asset-classes')")
    public String list(@RequestParam(required = false) Long editId,
                       @RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Pageable pageable = WebListSupport.pageable(page, pageSize);
        var result = WebListSupport.pagedList(q, pageable,
                assetClassRepository::findAll,
                assetClassRepository::search);
        model.addAttribute("activePage", "asset-classes");
        model.addAttribute("assetClasses", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        // Only top-level classes may be a parent — one level, enforced by
        // trg_asset_classes_single_level. Offering a sub-class here would produce a form whose
        // only outcome is an error message.
        List<AssetClass> parentCandidates = assetClassRepository.findByParentIdIsNullOrderByIdDesc();
        model.addAttribute("parentCandidates", parentCandidates);
        // The list's "parent" column resolves an id to a name without a query per row — and
        // without a second unbounded read, because a parent is by definition top-level and is
        // therefore already in the list above.
        model.addAttribute("assetClassLabelById", parentCandidates.stream()
                .collect(java.util.stream.Collectors.toMap(
                        AssetClass::getId, AssetClass::getName, (a, b) -> a)));
        if (editId != null) {
            assetClassRepository.findById(editId).ifPresent(e -> {
                model.addAttribute("editEntity", e);
                // A class that already has children cannot itself become one, so the picker is
                // disabled rather than offered and then refused.
                model.addAttribute("editHasChildren", assetClassRepository.existsByParentId(e.getId()));
            });
        }
        model.addAttribute("editHasChildren",
                model.getAttribute("editHasChildren") != null && (boolean) model.getAttribute("editHasChildren"));
        return "asset-classes";
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/asset-classes')")
    public String create(@ModelAttribute AssetClass form, RedirectAttributes ra) {
        String name = form.getName() == null ? null : form.getName().trim();
        form.setName(name);
        uniquenessValidator.validateAssetClass(null, name);
        try {
            assertParentIsTopLevel(null, form.getParentId());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/asset-classes";
        }
        long now = System.currentTimeMillis();
        form.setCreatedAt(now);
        form.setUpdatedAt(now);
        assetClassRepository.save(form);
        ra.addFlashAttribute("successMessage", FaMessages.assetClassCreated());
        return "redirect:/asset-classes";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{id}')")
    public String update(@PathVariable Long id, @ModelAttribute AssetClass form, RedirectAttributes ra) {
        try {
            assertParentIsTopLevel(id, form.getParentId());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/asset-classes";
        }
        assetClassRepository.findById(id).ifPresent(e -> {
            String name = form.getName() == null ? null : form.getName().trim();
            uniquenessValidator.validateAssetClass(id, name);
            e.setName(name);
            e.setParentId(form.getParentId());
            e.setUpdatedAt(System.currentTimeMillis());
            assetClassRepository.save(e);
        });
        ra.addFlashAttribute("successMessage", FaMessages.assetClassUpdated());
        return "redirect:/asset-classes";
    }

    /**
     * Two settings a class field may not carry, refused with a sentence rather than dropped:
     *
     * <ul>
     *   <li><b>Free entry on the asset's {@code status} field</b> (roadmap §31). That vocabulary is
     *       what the asset-status workflow proposes, approves and reports on; a status somebody
     *       typed is one no request can apply and no report can group, and it would be proposed
     *       as the asset's new state the moment the round is completed.</li>
     *   <li><b>A signature that covers the whole round</b> (roadmap §32). A class field is asked of
     *       one asset; its form cannot vouch for the other assets on the round. Only a round-level
     *       question may carry {@code ROUND}.</li>
     * </ul>
     */
    private static void assertBehaviourFitsAClassField(String key, FieldValidationSupport.FieldBehaviour behaviour) {
        if (behaviour.allowCustom() && com.hnp.backendofflinefirst.service.AssetStatusService.isStatusKey(key)) {
            throw new IllegalArgumentException("The asset status field cannot accept typed answers.");
        }
        // The status vocabulary drives the asset-status workflow, which reads it as a select's
        // options; a status drawn from a reference list would be one no request could act on.
        if (behaviour.lookupList() != null && com.hnp.backendofflinefirst.service.AssetStatusService.isStatusKey(key)) {
            throw new IllegalArgumentException("The asset status field cannot be a lookup field.");
        }
        if (behaviour.signatureScope() == com.hnp.backendofflinefirst.domain.SignatureScope.ROUND) {
            throw new IllegalArgumentException("Only a round-level question may sign for the whole round.");
        }
    }

    /**
     * The one-level rule, checked here so the operator gets a sentence rather than a 500.
     *
     * <p>{@code trg_asset_classes_single_level} enforces it in the database as well, and that
     * is the one that counts — the Excel import writes this table too. This check exists only
     * so the admin panel can say which class is the problem.
     */
    private void assertParentIsTopLevel(Long id, Long parentId) {
        if (parentId == null) {
            return;
        }
        if (id != null && parentId.equals(id)) {
            throw new IllegalArgumentException("A class cannot be its own parent.");
        }
        AssetClass parent = assetClassRepository.findById(parentId)
                .orElseThrow(() -> new IllegalArgumentException("The selected parent class no longer exists."));
        if (parent.getParentId() != null) {
            throw new IllegalArgumentException(
                    "Asset class nesting is limited to one level: '" + parent.getName()
                            + "' is itself a sub-class.");
        }
        if (id != null && assetClassRepository.existsByParentId(id)) {
            throw new IllegalArgumentException(
                    "This class already has sub-classes and cannot itself become one.");
        }
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        assetClassRepository.deleteById(id);
        referenceDocumentLinkCleaner.unlinkOwner(
                com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType.ASSET_CLASS, id);
        ra.addFlashAttribute("successMessage", FaMessages.assetClassDeleted());
        return "redirect:/asset-classes";
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/asset-classes')")
    public void export(HttpServletResponse response) throws IOException {
        excelExportService.exportAssetClasses(response);
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('POST:/asset-classes/import')")
    public String importExcel(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importAssetClasses(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/asset-classes";
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('GET:/asset-classes/import-template')")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"asset-classes-template.xlsx\"");
        try (var wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("asset-classes");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("name");
            wb.write(response.getOutputStream());
        }
    }

    @GetMapping("/{classId}/fields")
    @PreAuthorize("hasAuthority('GET:/asset-classes/{classId}/fields')")
    public String fields(@PathVariable Long classId,
                         @RequestParam(required = false) Long editId,
                         @RequestParam(required = false) String inheritKey,
                         @RequestParam(required = false) String q,
                         @RequestParam(defaultValue = "0") int page,
                         @RequestParam(required = false) Integer size,
                         Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Pageable pageable = WebListSupport.pageable(page, pageSize);
        var result = WebListSupport.pagedList(q, pageable,
                p -> fieldDefinitionRepository.findByClassId(classId, p),
                (term, p) -> fieldDefinitionRepository.searchByClassId(classId, term, p));
        model.addAttribute("activePage", "asset-classes");
        assetClassRepository.findById(classId).ifPresent(c -> model.addAttribute("assetClass", c));
        model.addAttribute("fieldDefs", result.getContent());
        // One list for both modals. They used to carry their own hardcoded options and drifted:
        // the edit modal was missing image/audio/video/location, so editing such a field found no
        // matching option, fell back to the first one, and silently retyped the field to number.
        model.addAttribute("dataTypeLabels", FieldDataTypes.labels());
        WebListSupport.addPagination(model, result, q, page, pageSize);

        // --- what a SUB-CLASS inherits -------------------------------------------------------
        //
        // Inheritance happens when a schema is RESOLVED, not in the table: a sub-class holds
        // only the fields it overrides or adds, and a brand-new one holds none. This page read
        // `findByClassId` alone, so it opened EMPTY for a sub-class that is in fact already
        // carrying every parameter of its parent — the log sheets were right and the admin
        // screen was lying.
        //
        // Shown read-only, and deliberately NOT copied into the table on creation: a copy would
        // sever the inheritance, and a parameter added to the parent afterwards would never
        // reach the sub-class. Overriding one is an explicit act, which the page offers per row.
        List<FieldDefinition> inherited = List.of();
        List<FieldDefinition> inheritedDisabled = List.of();
        Long parentId = assetClassRepository.findById(classId)
                .map(AssetClass::getParentId).orElse(null);
        if (parentId != null) {
            Set<String> ownKeys = fieldDefinitionRepository.findByClassId(classId).stream()
                    .filter(fd -> !fd.isDeleted() && fd.getKey() != null)
                    .map(fd -> fd.getKey().toLowerCase(java.util.Locale.ROOT))
                    .collect(java.util.stream.Collectors.toSet());
            List<FieldDefinition> fromParent = fieldDefinitionRepository.findByClassId(parentId).stream()
                    .filter(fd -> fd.getKey() != null)
                    // A key the sub-class already defines is not inherited — its own row wins,
                    // and showing both would say the field exists twice. A sub-class row that is
                    // switched OFF is not in `ownKeys`, so the parent's row reappears here: that
                    // is correct, and it is what the administrator needs to see. Switching an
                    // override off means "stop overriding", not "suppress the parent's field".
                    .filter(fd -> !ownKeys.contains(fd.getKey().toLowerCase(java.util.Locale.ROOT)))
                    .sorted(java.util.Comparator
                            .comparing((FieldDefinition fd) -> fd.getOrder() != null ? fd.getOrder() : Integer.MAX_VALUE)
                            .thenComparing(FieldDefinition::getKey,
                                    java.util.Comparator.nullsLast(String::compareTo)))
                    .toList();
            inherited = fromParent.stream().filter(fd -> !fd.isDeleted()).toList();
            // Shown, greyed, with no «override» action: the parent switched this one off, so it
            // is not on this sub-class's forms either. Listing it is the only way the
            // administrator learns that from here rather than by opening the parent's page.
            inheritedDisabled = fromParent.stream().filter(FieldDefinition::isDeleted).toList();
            assetClassRepository.findById(parentId)
                    .ifPresent(parent -> model.addAttribute("parentClass", parent));
        }
        model.addAttribute("inheritedFields", inherited);
        model.addAttribute("inheritedDisabledFields", inheritedDisabled);

        // Which siblings a state condition may read. UNPAGED on purpose: `fieldDefs` above is a
        // page, and offering only the current page's fields would make a gate on parameter 30 of
        // 40 unreachable — and, worse, reachable again after the admin paged, so the same field
        // would be configurable or not depending on where they happened to be standing.
        model.addAttribute("gateCandidates", gateCandidates(classId));
        model.addAttribute("gateOperatorLabels", FieldGateOperators.labels());

        // «بازنویسی» on an inherited row: open the create form already filled with the parent's
        // values, so overriding one parameter does not mean retyping its unit, type, order and
        // bands from memory — which is how a sub-class ends up subtly different by accident.
        if (inheritKey != null && !inheritKey.isBlank()) {
            inherited.stream()
                    .filter(fd -> inheritKey.equalsIgnoreCase(fd.getKey()))
                    .findFirst()
                    .ifPresent(fd -> {
                        model.addAttribute("prefillEntity", fd);
                        model.addAttribute("prefillSelectOptions", formatSelectOptions(fd.getValidation()));
                        model.addAttribute("prefillDataTypeLabels",
                                FieldDataTypes.labelsIncluding(fd.getDataType()));
                    });
        }
        if (editId != null) {
            fieldDefinitionRepository.findByIdAndClassId(editId, classId).ifPresent(e -> {
                model.addAttribute("editEntity", e);
                model.addAttribute("editSelectOptions", formatSelectOptions(e.getValidation()));
                // The edit dropdown carries the field's own type even when it is one this build
                // no longer offers, so reopening the field can never silently retype it.
                model.addAttribute("editDataTypeLabels", FieldDataTypes.labelsIncluding(e.getDataType()));
            });
        }
        // The lists a lookup field may draw from (roadmap §31 Phase 2) — active first; the editor
        // offers active ones plus whichever list the field being edited already names.
        model.addAttribute("lookupLists", lookupListService.findAllForPicker());
        boolean canEditFields = may("POST:/asset-classes/{classId}/fields");
        model.addAttribute("instructionEditor", true);
        model.addAttribute("canManage", canEditFields);
        List<com.hnp.backendofflinefirst.entity.InstructionBlock> classTexts =
                instructionBlockService.active(com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_CLASS, classId);
        model.addAttribute("instructionBlocks", classTexts);
        // Every active field of the class, not the page of the table being shown.
        InstructionBlockEditor.putPlacement(model, fieldDefinitionRepository.findByClassId(classId).stream()
                .filter(f -> !f.isDeleted())
                .map(f -> com.hnp.backendofflinefirst.domain.FormLayout.Anchor.of(f.getOrder(), f.getLabel()))
                .toList(), List.of(), classTexts);
        model.addAttribute("questionsBasePath", "/asset-classes/" + classId + "/fields");
        return "field-definitions";
    }

    @PostMapping("/{classId}/fields/instructions")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{classId}/fields')")
    public String addInstruction(@PathVariable Long classId,
                                 @RequestParam String body,
                                 @RequestParam(required = false) String order,
                                 RedirectAttributes ra) {
        if (assetClassRepository.findById(classId).isEmpty()) {
            ra.addFlashAttribute("errorMessage", "کلاس دارایی یافت نشد.");
            return "redirect:/asset-classes";
        }
        return instructionBlockEditor.add(
                com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_CLASS, classId, body, order,
                "/asset-classes/" + classId + "/fields", ra);
    }

    @PostMapping("/{classId}/fields/instructions/{blockId}")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{classId}/fields')")
    public String updateInstruction(@PathVariable Long classId,
                                    @PathVariable Long blockId,
                                    @RequestParam String body,
                                    @RequestParam(required = false) String order,
                                    RedirectAttributes ra) {
        return instructionBlockEditor.update(
                com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_CLASS, classId, blockId, body, order,
                "/asset-classes/" + classId + "/fields", ra);
    }

    @PostMapping("/{classId}/fields/instructions/{blockId}/retire")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{classId}/fields')")
    public String retireInstruction(@PathVariable Long classId,
                                    @PathVariable Long blockId,
                                    RedirectAttributes ra) {
        return instructionBlockEditor.retire(
                com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_CLASS, classId, blockId,
                "/asset-classes/" + classId + "/fields", ra);
    }

    private static boolean may(String authority) {
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    @GetMapping("/{classId}/fields/export")
    @PreAuthorize("hasAuthority('GET:/asset-classes/{classId}/fields')")
    public void exportFields(@PathVariable Long classId, HttpServletResponse response) throws IOException {
        excelExportService.exportFieldDefinitions(classId, response);
    }

    @PostMapping("/{classId}/fields")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{classId}/fields')")
    public String addField(@PathVariable Long classId,
                           @ModelAttribute FieldDefinition form,
                           @RequestParam(required = false) String selectOptions,
                           @RequestParam(required = false) Double warningMin,
                           @RequestParam(required = false) Double warningMax,
                           @RequestParam(required = false) Double dangerMin,
                           @RequestParam(required = false) Double dangerMax,
                           @RequestParam(required = false) Double rateMaxDelta,
                           @RequestParam(required = false) String warningOptions,
                           @RequestParam(required = false) String dangerOptions,
                           // How this field may be filled from a label (text/number only). Absent from an
                           // older form post, which reads as "typed", exactly as every field was before.
                           @RequestParam(name = "scanSources", required = false) java.util.List<String> scanSources,
                           @RequestParam(name = "scanManual", required = false) Boolean scanManualChecked,
                           // Says the checkbox was on the form at all. Its own name, never a second "scanManual":
                           // Spring reads the FIRST of two values, so that shape could never store a tick.
                           @RequestParam(name = "_scanManual", required = false) String scanManualMarker,
                           // The state condition: which sibling to read, how to compare, and what
                           // against. All three absent from an older form post, which reads as
                           // "no condition" — exactly how every field behaved before state conditions existed.
                           @RequestParam(required = false) String conditionField,
                           @RequestParam(required = false) String conditionOp,
                           @RequestParam(required = false) String conditionOperand,
                           // Roadmap §31: free entry on a choice field. The marker has its own
                           // name (AGENTS.md #171); absent means «not allowed».
                           @RequestParam(name = "allowCustom", required = false) Boolean allowCustomChecked,
                           @RequestParam(name = "_allowCustom", required = false) String allowCustomMarker,
                           // Roadmap §32: what a signature field vouches for. Blank = the default.
                           @RequestParam(required = false) String signatureScope,
                           // Roadmap §40: what a number may be at all. Must reach build(), which is a
                           // rebuild (AGENTS.md #154) — an editor that dropped these would erase a stored
                           // limit on every save. The checkbox's marker has its own name (AGENTS.md #171).
                           @RequestParam(required = false) Double entryMin,
                           @RequestParam(required = false) Double entryMax,
                           @RequestParam(name = "integerOnly", required = false) Boolean integerOnlyChecked,
                           @RequestParam(name = "_integerOnly", required = false) String integerOnlyMarker,
                           // Roadmap §31 Phase 2: the reference list a lookup field draws from — checked to
                           // exist before build(), which has no database and would otherwise store a dangling code.
                           @RequestParam(required = false) String lookupList,
                           // Roadmap §31: the picker may offer «use this code». Must reach build() (#154);
                           // the marker has its own name (#171), and absent means off.
                           @RequestParam(name = "lookupAcceptsUnlistedCode", required = false) Boolean lookupAcceptsCodeChecked,
                           @RequestParam(name = "_lookupAcceptsUnlistedCode", required = false) String lookupAcceptsCodeMarker,
                           // Roadmap §64: a calculated field's formula — see CalculatedFieldForm.
                           @RequestParam(required = false) String calcOp,
                           @RequestParam(required = false) String calcScale,
                           @RequestParam(name = "calcOperand", required = false) java.util.List<String> calcOperands,
                           @RequestParam(name = "calcConstant", required = false) java.util.List<String> calcConstants,
                           RedirectAttributes ra) {
        long now = System.currentTimeMillis();
        form.setClassId(classId);
        String key = form.getKey() == null ? null : form.getKey().trim();
        form.setKey(key);
        if (!FieldDataTypes.isValid(form.getDataType())) {
            // A dropdown is not a boundary. Storing a type nothing can render would make the
            // field unanswerable on the tablet and unvalidatable here.
            ra.addFlashAttribute("errorMessage",
                    FaMessages.fieldDefinitionInvalidDataType(form.getDataType()));
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        uniquenessValidator.validateFieldDefinition(null, classId, key);
        assertGateTarget(classId, key, conditionField);
        FieldValidationSupport.FieldBehaviour behaviour = FieldValidationSupport.FieldBehaviour.fromForm(
                allowCustomMarker, allowCustomChecked, signatureScope,
                FieldValidationSupport.EntryLimit.fromForm(entryMin, entryMax, integerOnlyMarker, integerOnlyChecked),
                lookupListService.listCodeForField(form.getDataType(), lookupList),
                lookupAcceptsCodeMarker, lookupAcceptsCodeChecked, rateMaxDelta);
        assertBehaviourFitsAClassField(key, behaviour);
        try {
            form.setHelpText(com.hnp.backendofflinefirst.domain.FieldHelpTexts.normalise(form.getHelpText()));
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        form.setVersion(1);
        form.setDeleted(false);
        form.setSynced(false);
        form.setCreatedAt(now);
        form.setUpdatedAt(now);
        form.setValidation(CalculatedFieldForm.apply(FieldValidationSupport.build(
                form.getDataType(), selectOptions, warningMin, warningMax, dangerMin, dangerMax,
                warningOptions, dangerOptions, scanSources,
                FieldValidationSupport.scanManualFromForm(scanManualMarker, scanManualChecked),
                new FieldValidationSupport.GateSpec(conditionField, conditionOp, conditionOperand),
                behaviour), form.getDataType(), form.isRequired(), calcOp, calcScale, calcOperands, calcConstants,
                key, CalculatedFieldGuard.ofDefinitions(gateCandidates(classId))));
        fieldDefinitionRepository.save(form);
        ra.addFlashAttribute("successMessage", FaMessages.fieldDefinitionCreated());
        return "redirect:/asset-classes/" + classId + "/fields";
    }

    @PostMapping("/{classId}/fields/{fieldId}")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{classId}/fields/{fieldId}')")
    public String updateField(@PathVariable Long classId,
                              @PathVariable Long fieldId,
                              @ModelAttribute FieldDefinition form,
                              @RequestParam(required = false) String selectOptions,
                              @RequestParam(required = false) Double warningMin,
                              @RequestParam(required = false) Double warningMax,
                              @RequestParam(required = false) Double dangerMin,
                              @RequestParam(required = false) Double dangerMax,
                           @RequestParam(required = false) Double rateMaxDelta,
                              @RequestParam(required = false) String warningOptions,
                              @RequestParam(required = false) String dangerOptions,
                              // How this field may be filled from a label (text/number only). Absent from an
                              // older form post, which reads as "typed", exactly as every field was before.
                              @RequestParam(name = "scanSources", required = false) java.util.List<String> scanSources,
                              @RequestParam(name = "scanManual", required = false) Boolean scanManualChecked,
                              // Says the checkbox was on the form at all. Its own name, never a second "scanManual":
                              // Spring reads the FIRST of two values, so that shape could never store a tick.
                              @RequestParam(name = "_scanManual", required = false) String scanManualMarker,
                              // See addField: absent means "no condition", which is what every
                              // field carried before state conditions, and what the ten-argument build writes.
                              @RequestParam(required = false) String conditionField,
                              @RequestParam(required = false) String conditionOp,
                              @RequestParam(required = false) String conditionOperand,
                              // See addField. Must reach build(): it is a rebuild, so omitting it
                              // would erase a stored «allowCustom» on every save (AGENTS.md #154).
                              @RequestParam(name = "allowCustom", required = false) Boolean allowCustomChecked,
                              @RequestParam(name = "_allowCustom", required = false) String allowCustomMarker,
                              @RequestParam(required = false) String signatureScope,
                              // Roadmap §40: what a number may be at all. Must reach build(), which is a
                              // rebuild (AGENTS.md #154) — an editor that dropped these would erase a stored
                              // limit on every save. The checkbox's marker has its own name (AGENTS.md #171).
                              @RequestParam(required = false) Double entryMin,
                              @RequestParam(required = false) Double entryMax,
                              @RequestParam(name = "integerOnly", required = false) Boolean integerOnlyChecked,
                              @RequestParam(name = "_integerOnly", required = false) String integerOnlyMarker,
                              // Roadmap §31 Phase 2: the reference list a lookup field draws from — checked to
                              // exist before build(), which has no database and would otherwise store a dangling code.
                              @RequestParam(required = false) String lookupList,
                              // Roadmap §31: the picker may offer «use this code». Must reach build() (#154);
                              // the marker has its own name (#171), and absent means off.
                              @RequestParam(name = "lookupAcceptsUnlistedCode", required = false) Boolean lookupAcceptsCodeChecked,
                              @RequestParam(name = "_lookupAcceptsUnlistedCode", required = false) String lookupAcceptsCodeMarker,
                              @RequestParam(required = false) String calcOp,
                              @RequestParam(required = false) String calcScale,
                              @RequestParam(name = "calcOperand", required = false) java.util.List<String> calcOperands,
                              @RequestParam(name = "calcConstant", required = false) java.util.List<String> calcConstants,
                              RedirectAttributes ra) {
        var field = fieldDefinitionRepository.findByIdAndClassId(fieldId, classId);
        if (field.isEmpty()) {
            ra.addFlashAttribute("errorMessage", FaMessages.fieldDefinitionNotInClass());
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        FieldDefinition e = field.get();
        String key = form.getKey() == null ? null : form.getKey().trim();
        if (!FieldDataTypes.isValidFor(form.getDataType(), e.getDataType())) {
            // Refused before `e` is touched: it is attached for the whole request under Open
            // Session In View, so a half-applied edit would still be flushed. Keeping the type a
            // legacy field already has is allowed — see `labelsIncluding`.
            ra.addFlashAttribute("errorMessage",
                    FaMessages.fieldDefinitionInvalidDataType(form.getDataType()));
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        uniquenessValidator.validateFieldDefinition(fieldId, classId, key);
        // Against the key as POSTED, not the stored one: a rename and a self-referencing gate can
        // arrive in the same save, and checking the old key would let the new name through.
        assertGateTarget(classId, key, conditionField);
        FieldValidationSupport.FieldBehaviour behaviour = FieldValidationSupport.FieldBehaviour.fromForm(
                allowCustomMarker, allowCustomChecked, signatureScope,
                FieldValidationSupport.EntryLimit.fromForm(entryMin, entryMax, integerOnlyMarker, integerOnlyChecked),
                lookupListService.listCodeForField(form.getDataType(), lookupList),
                lookupAcceptsCodeMarker, lookupAcceptsCodeChecked, rateMaxDelta);
        assertBehaviourFitsAClassField(key, behaviour);
        // Validate (may throw on min > max) before touching the managed entity — `e` is
        // attached for the whole request under Open Session In View, so mutating it first
        // would leave a partially-updated entity dirty in the persistence context if this
        // throws. Same precaution as the uniqueness check above.
        Map<String, Object> validation = CalculatedFieldForm.apply(FieldValidationSupport.build(
                form.getDataType(), selectOptions, warningMin, warningMax, dangerMin, dangerMax,
                warningOptions, dangerOptions, scanSources,
                FieldValidationSupport.scanManualFromForm(scanManualMarker, scanManualChecked),
                new FieldValidationSupport.GateSpec(conditionField, conditionOp, conditionOperand),
                behaviour), form.getDataType(), form.isRequired(), calcOp, calcScale, calcOperands, calcConstants,
                key, CalculatedFieldGuard.ofDefinitions(gateCandidates(classId)));
        // An operand cannot change type or name under a formula that reads it (roadmap §64).
        CalculatedFieldGuard.assertNotAnOperand(CalculatedFieldGuard.Field.of(e), key, form.getDataType(), formulaOwners(classId));
        final String helpText;
        try {
            helpText = com.hnp.backendofflinefirst.domain.FieldHelpTexts.normalise(form.getHelpText());
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        e.setKey(key);
        e.setLabel(form.getLabel());
        e.setDataType(form.getDataType());
        e.setUnit(form.getUnit());
        e.setHelpText(helpText);
        e.setRequired(form.isRequired());
        e.setOrder(form.getOrder());
        e.setValidation(validation);
        e.setVersion(e.getVersion() == null ? 1 : e.getVersion() + 1);
        e.setUpdatedAt(System.currentTimeMillis());
        fieldDefinitionRepository.save(e);
        ra.addFlashAttribute("successMessage", FaMessages.fieldDefinitionUpdated());
        return "redirect:/asset-classes/" + classId + "/fields";
    }

    /**
     * Switches a parameter off, or back on.
     *
     * <p><strong>Off is not gone, and that is the entire point.</strong> The row stays, with
     * its bands, its vocabulary and its id. A sheet raised while the parameter existed froze
     * its own copy of the schema and keeps rendering it; a reading already stored keeps the
     * definition that names it, so the reports can still label it, give it a unit and judge
     * its severity. What changes is only what happens <em>next</em>: the parameter is not
     * captured into the next sheet's snapshot, so it is not offered on a new round and never
     * reaches a tablet.
     *
     * <p><strong>A target state, not a toggle.</strong> Two administrators clicking at once
     * both get the state they asked for; a toggle would hand the second one the opposite of
     * what their screen showed. Idempotent for the same reason.
     *
     * <p>{@code version} is bumped and {@code synced} cleared exactly as an edit does — this
     * <em>is</em> an edit of the definition, and the sync bookkeeping must not be able to tell
     * the two apart.
     */
    @PostMapping("/{classId}/fields/{fieldId}/state")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{classId}/fields/{fieldId}/state')")
    public String setFieldState(@PathVariable Long classId,
                                @PathVariable Long fieldId,
                                @RequestParam boolean disabled,
                                RedirectAttributes ra) {
        var field = fieldDefinitionRepository.findByIdAndClassId(fieldId, classId);
        if (field.isEmpty()) {
            ra.addFlashAttribute("errorMessage", FaMessages.fieldDefinitionNotInClass());
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        FieldDefinition e = field.get();
        if (disabled) {
            CalculatedFieldGuard.assertUnused(CalculatedFieldGuard.Field.of(e), formulaOwners(classId));
        }
        if (e.isDeleted() != disabled) {
            e.setDeleted(disabled);
            e.setVersion(e.getVersion() == null ? 1 : e.getVersion() + 1);
            e.setSynced(false);
            e.setUpdatedAt(System.currentTimeMillis());
            fieldDefinitionRepository.save(e);
        }
        ra.addFlashAttribute("successMessage", disabled
                ? FaMessages.fieldDefinitionDisabled()
                : FaMessages.fieldDefinitionEnabled());
        return "redirect:/asset-classes/" + classId + "/fields";
    }

    /**
     * Removes a parameter outright — and only one that nothing refers to.
     *
     * <p>This used to be an unguarded {@code delete()}, and it is how three attachment
     * readings on the operational database came to belong to no definition: the values stay
     * in {@code form_data} under a key nothing can resolve, so the reports print a bare key,
     * no unit, and {@code OK} for whatever it was. Now anything that would be stranded — a
     * reading, a superseded reading, a band an administrator set on one machine — refuses the
     * delete and points at «disable», which keeps all of it and still stops the parameter
     * appearing on new rounds.
     *
     * <p>The guard asks about this class <strong>and its sub-classes</strong>: a parent's
     * parameter is inherited, so its readings are stored on entries carrying the sub-class's
     * id, and asking about the parent alone would answer "unreferenced" for a parameter with
     * a thousand readings.
     *
     * <p>The narrow case it still allows — a parameter created, never answered, and removed
     * again — is the one a tombstone would only clutter the list with.
     */
    @PostMapping("/{classId}/fields/{fieldId}/delete")
    @PreAuthorize("hasAuthority('POST:/asset-classes/{classId}/fields/{fieldId}/delete')")
    public String deleteField(@PathVariable Long classId,
                              @PathVariable Long fieldId,
                              RedirectAttributes ra) {
        var field = fieldDefinitionRepository.findByIdAndClassId(fieldId, classId);
        if (field.isEmpty()) {
            ra.addFlashAttribute("errorMessage", FaMessages.fieldDefinitionNotInClass());
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        FieldDefinition e = field.get();
        CalculatedFieldGuard.assertUnused(CalculatedFieldGuard.Field.of(e), formulaOwners(classId));
        if (e.getKey() != null && fieldDefinitionRepository.isFieldKeyReferenced(
                classAndSubClassIds(classId), e.getKey())) {
            ra.addFlashAttribute("errorMessage", FaMessages.fieldDefinitionInUseUseDisable());
            return "redirect:/asset-classes/" + classId + "/fields";
        }
        fieldDefinitionRepository.delete(e);
        ra.addFlashAttribute("successMessage", FaMessages.fieldDefinitionDeleted());
        return "redirect:/asset-classes/" + classId + "/fields";
    }

    /** This class plus every class that inherits from it. One level deep, so one query. */
    private Set<Long> classAndSubClassIds(Long classId) {
        Set<Long> ids = new java.util.LinkedHashSet<>();
        ids.add(classId);
        assetClassRepository.findByParentIdOrderByNameAsc(classId)
                .forEach(child -> ids.add(child.getId()));
        return ids;
    }

    /**
     * The siblings a state condition on this class may read: the class's own live parameters
     * plus the ones it inherits and has not shadowed.
     *
     * <p>Inherited ones are included because inheritance is resolved, not copied — a sub-class
     * that adds «current» can perfectly well gate it on the parent's «status», and refusing that
     * would force every sub-class to re-declare a parameter purely to be able to point at it.
     * Shadowed parent rows are left out for the same reason the page leaves them out: the
     * sub-class's own row is the one that exists.
     */
    /** Every field whose formula may name a field of this class: its own and its sub-classes'. */
    private List<CalculatedFieldGuard.Field> formulaOwners(Long classId) {
        List<FieldDefinition> out = new java.util.ArrayList<>();
        for (Long id : classAndSubClassIds(classId)) {
            out.addAll(fieldDefinitionRepository.findByClassId(id));
        }
        return CalculatedFieldGuard.ofDefinitions(out);
    }

    private List<FieldDefinition> gateCandidates(Long classId) {
        List<FieldDefinition> own = fieldDefinitionRepository.findByClassId(classId).stream()
                .filter(fd -> !fd.isDeleted() && fd.getKey() != null)
                .toList();
        Set<String> ownKeys = own.stream()
                .map(fd -> fd.getKey().toLowerCase(java.util.Locale.ROOT))
                .collect(java.util.stream.Collectors.toSet());
        List<FieldDefinition> out = new java.util.ArrayList<>(own);
        Long parentId = assetClassRepository.findById(classId)
                .map(AssetClass::getParentId).orElse(null);
        if (parentId != null) {
            fieldDefinitionRepository.findByClassId(parentId).stream()
                    .filter(fd -> !fd.isDeleted() && fd.getKey() != null)
                    .filter(fd -> !ownKeys.contains(fd.getKey().toLowerCase(java.util.Locale.ROOT)))
                    .forEach(out::add);
        }
        out.sort(Comparator
                .comparing((FieldDefinition fd) -> fd.getOrder() != null ? fd.getOrder() : Integer.MAX_VALUE)
                .thenComparing(FieldDefinition::getKey, Comparator.nullsLast(String::compareTo)));
        return out;
    }

    /**
     * Refuses a gate that can never match — which is the only failure mode worth the check.
     *
     * <p>A gate naming a key the class does not have is not an inert typo: the field is then
     * suppressed on <em>every</em> reading, so a danger band an administrator believes they
     * configured silently judges nothing at all. That is the same silence
     * {@code AssetFieldResolver} documents for a case-mismatched override key, and it is worse
     * here because there is no band left standing to notice.
     *
     * <p>Self-reference is refused separately. It does not recurse — the gate reads the stored
     * <em>value</em> of a sibling, never its severity — so it is safe; it is just never what
     * anybody means, and «judge my band only when my own value is above 0» is a sentence that
     * costs a reader ten minutes.
     */
    private void assertGateTarget(Long classId, String ownKey, String gateField) {
        if (gateField == null || gateField.isBlank()) {
            return;
        }
        String wanted = gateField.trim().toLowerCase(java.util.Locale.ROOT);
        if (ownKey != null && wanted.equals(ownKey.trim().toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException(
                    "A state condition must read another parameter, not the field it is on.");
        }
        boolean exists = gateCandidates(classId).stream()
                .anyMatch(fd -> wanted.equals(fd.getKey().toLowerCase(java.util.Locale.ROOT)));
        if (!exists) {
            throw new IllegalArgumentException(
                    "State condition parameter '" + gateField.trim() + "' is not on this class.");
        }
    }

    @SuppressWarnings("unchecked")
    private static String formatSelectOptions(Map<String, Object> validation) {
        if (validation == null || !validation.containsKey(FieldValidationSupport.KEY_OPTIONS)) return "";
        Object opts = validation.get(FieldValidationSupport.KEY_OPTIONS);
        if (opts instanceof List<?> list) {
            return list.stream().map(String::valueOf).reduce((a, b) -> a + "\n" + b).orElse("");
        }
        return "";
    }
}
