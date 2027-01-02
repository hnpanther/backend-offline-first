package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.AssetClassOptions;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.AssetFieldOverrideService;
import com.hnp.backendofflinefirst.dto.AssetFieldOverrideForm;
import com.hnp.backendofflinefirst.domain.FieldDataTypes;
import com.hnp.backendofflinefirst.domain.FieldGateOperators;
import com.hnp.backendofflinefirst.domain.FieldSource;
import com.hnp.backendofflinefirst.dto.ImportResult;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.service.AssetEntryService;
import com.hnp.backendofflinefirst.service.ExcelExportService;
import com.hnp.backendofflinefirst.service.ExcelImportService;
import com.hnp.backendofflinefirst.service.LookupListService;
import com.hnp.backendofflinefirst.service.MasterDataDeleteService;
import com.hnp.backendofflinefirst.service.MasterDataOptionsService;
import com.hnp.backendofflinefirst.service.MasterDataScopeService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.ui.ImportWebSupport;
import com.hnp.backendofflinefirst.ui.WebBulkDeleteSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/asset-entries")
@RequiredArgsConstructor
public class AssetEntryWebController {

    private final AssetEntryRepository assetEntryRepository;
    private final AssetFieldOverrideService fieldOverrideService;
    private final AssetAccessService assetAccessService;
    private final MasterDataScopeService masterDataScopeService;
    private final AssetClassRepository assetClassRepository;
    private final AssetEntryService assetEntryService;
    private final com.hnp.backendofflinefirst.service.TemplateCoverageService templateCoverageService;
    private final ExcelImportService excelImportService;
    private final ExcelExportService excelExportService;
    private final MasterDataDeleteService deleteService;
    private final MasterDataOptionsService masterDataOptionsService;
    private final LookupListService lookupListService;
    private final ReferenceLabelService labels;
    private final com.hnp.backendofflinefirst.service.AssetCardService assetCardService;
    private final com.hnp.backendofflinefirst.service.InstructionBlockService instructionBlockService;
    private final InstructionBlockEditor instructionBlockEditor;
    private final com.hnp.backendofflinefirst.repository.FieldDefinitionRepository fieldDefinitionRepository;
    private final com.hnp.backendofflinefirst.service.alarm.AlarmRuleService alarmRuleService;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/asset-entries')")
    public String list(@RequestParam(required = false) Long editId,
                       @RequestParam(required = false) String q,
                       @RequestParam(required = false) Long classId,
                       @RequestParam(required = false) String alarm,
                       // «تنظیمات اختصاصی»: rule / ranges / fields / any; anything else is no filter.
                       @RequestParam(required = false) String own,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Pageable pageable = WebListSupport.pageable(page, pageSize);
        // Filtered in SQL, never in Java: "show me only the pumps" has to mean every pump in the
        // registry, not the pumps that happen to be on the page already loaded.
        // Scoped, not raw. For a plant-wide caller this runs the identical query it always
        // did; for a unit-scoped one it narrows to their units instead of handing them the
        // whole register. Nobody is unit-scoped here today — see security.md F1 — and that is
        // the point: the filter has to exist BEFORE the permission is granted, not after.
        // «فقط دارای آلارم باز»: any other value of alarm is the whole register, never a refusal.
        boolean liveAlarmOnly = "live".equals(alarm);
        var ownFilter = com.hnp.backendofflinefirst.domain.AssetOwnSettingFilter.parse(own);
        var result = assetAccessService.findVisibleFiltered(
                WebListSupport.searchTerm(q), classId, liveAlarmOnly, ownFilter, pageable);
        List<AssetEntry> entries = result.getContent();
        model.addAttribute("activePage", "asset-entries");
        model.addAttribute("assetEntries", entries);
        // What is live on each asset of this page — the worst open alarm (V57), live needs and a
        // condition other than NORMAL (V58) — for the «وضعیت جاری» column. Three queries for the page.
        model.addAttribute("assetMarks", assetCardService.marksFor(
                entries.stream().map(AssetEntry::getId).toList()));
        model.addAttribute("filterClassId", classId);
        model.addAttribute("filterLiveAlarm", liveAlarmOnly);
        model.addAttribute("filterOwn", ownFilter == null ? "" : ownFilter.param());
        // Which assets of this page have alarm behaviour of their own — one statement for the page.
        model.addAttribute("ownAlarmSettings", alarmRuleService.ownAlarmSettings(
                entries.stream().map(AssetEntry::getId).toList()));
        WebListSupport.addPagination(model, result, q, page, pageSize);
        // Every class, parents and sub-classes alike — the label map below has to
        // resolve a sub-class's name too, and a sub-class is a legitimate choice here.
        var assetClasses = assetClassRepository.findAllByOrderByIdDesc();
        model.addAttribute("classOptions", AssetClassOptions.of(assetClasses));
        // Reuse dropdown load for class labels; batch-load only distinct sub-functions on this page.
        model.addAttribute("assetClassLabelById", labels.assetClassLabelsFrom(assetClasses));
        model.addAttribute("subFunctionLabelById", labels.subFunctionLabelsFor(
                entries.stream()
                        .map(AssetEntry::getSubFunctionId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet())));
        if (editId != null) {
            // findVisible, not findById: the dialog must not render another unit's asset
            // just because its id was typed into the query string.
            assetAccessService.findVisible(editId).ifPresent(e -> addEditDialog(model, e));
        }
        return "asset-entries";
    }

    /**
     * The edit dialog alone, for {@code panel-edit-dialog.js}: opening it no longer renders the
     * list again (the list query, its class labels and its sub-function labels), and the list
     * behind the dialog stays exactly as the user filtered it.
     *
     * <p>Reuses the authority of the save it leads to, as {@code GET …/parameters} reuses the
     * list's (security.md §4): reading the form is the first step of editing the asset. The
     * object check is the same {@code findVisible} the list's {@code ?editId=} uses; an asset the
     * caller may not see is a 404, and the script then falls back to that address.
     */
    @GetMapping("/{id}/edit-form")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}')")
    public String editForm(@PathVariable Long id, Model model) {
        AssetEntry entity = assetAccessService.findVisible(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("classOptions", AssetClassOptions.of(assetClassRepository.findAll()));
        addEditDialog(model, entity);
        return "fragments/asset-entry-edit-form :: modalContent";
    }

    private void addEditDialog(Model model, AssetEntry entity) {
        if (entity.isActive()) {
            model.addAttribute("templateHolders", templateCoverageService.holdersOf(entity.getId()));
        }
        model.addAttribute("editEntity", entity);
        if (entity.getSubFunctionId() != null) {
            model.addAttribute("selectedSubFunction",
                    masterDataOptionsService.subFunctionOption(entity.getSubFunctionId()));
        }
    }

    @GetMapping("/options/sub-functions")
    @PreAuthorize("hasAuthority('GET:/asset-entries')")
    @ResponseBody
    public List<SelectOptionDto> subFunctionOptions(@RequestParam(required = false) String q,
                                                    @RequestParam(defaultValue = "30") int limit) {
        return masterDataOptionsService.searchSubFunctions(q, limit);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/asset-entries')")
    public String create(@ModelAttribute AssetEntry form, RedirectAttributes ra) {
        try {
            masterDataScopeService.requireNewSubFunction(null, form.getSubFunctionId());
            assetEntryService.create(form);
            ra.addFlashAttribute("successMessage", FaMessages.assetCreated());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/asset-entries";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}')")
    public String update(@PathVariable Long id, @ModelAttribute AssetEntry form, RedirectAttributes ra) {
        try {
            // Object-level check. @PreAuthorize proves the caller may edit *an* asset; only
            // this proves they may edit *this* one.
            AssetEntry before = assetAccessService.requireVisible(id);
            masterDataScopeService.requireNewSubFunction(before.getSubFunctionId(), form.getSubFunctionId());
            // Read first: the service changes this same object when both run in one session.
            boolean wasActive = before.isActive();
            assetEntryService.update(id, form);
            var holders = wasActive && !form.isActive() ? templateCoverageService.holdersOf(id) : null;
            ra.addFlashAttribute("successMessage", holders == null || holders.isEmpty() ? FaMessages.assetUpdated()
                    : FaMessages.assetRetiredFromTemplates(holders.visible().stream().map(t -> t.getName()).toList(), holders.hidden()));
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/asset-entries";
    }

    // ===========================================================================================
    // Per-asset parameters and bands (V5)
    // ===========================================================================================

    /**
     * The asset's own parameter screen, pre-filled from its class and sub-class.
     *
     * <p>Nobody starts from a blank form: an empty row is how a field quietly loses its band,
     * and a band an administrator believes is set is worse than one they know is not.
     *
     * <p>No permission of its own — a band is part of the asset, so this carries the same
     * {@code GET:/asset-entries} the registry does, and the POST carries the same
     * {@code POST:/asset-entries/{id}} an ordinary edit does.
     */
    @GetMapping("/{id}/parameters")
    @PreAuthorize("hasAuthority('GET:/asset-entries')")
    public String parameters(@PathVariable Long id, Model model, RedirectAttributes ra) {
        // A band is the number an operator's reading is judged against, so this screen gets
        // the same object check as the edit form — and matters more than it does there: a wrong
        // name is confusing, a wrong danger band means a reading that should alarm does not.
        AssetEntry asset = assetAccessService.findVisible(id).orElse(null);
        if (asset == null) {
            ra.addFlashAttribute("errorMessage", "دارایی یافت نشد.");
            return "redirect:/asset-entries";
        }
        model.addAttribute("activePage", "asset-entries");
        model.addAttribute("asset", asset);
        model.addAttribute("assetClassLabel",
                asset.getClassId() == null ? null : labels.assetClassLabel(asset.getClassId()));
        model.addAttribute("fieldSource", FieldSource.from(asset.getFieldSource()).name());
        // What the asset resolves to today, which is what the rows are filled with, and what
        // the class alone says, so the screen can show which rows actually differ.
        model.addAttribute("rows", fieldOverrideService.editorRows(asset));
        // The same vocabulary the class's field form offers — including lookup / lookupmulti.
        // An asset-added lookup carries its list code on the override (resolved through
        // LookupListService on save); without that picker the tablet would show an empty list.
        // Not «calculated»: its formula is a class's (AssetFieldOverrideService refuses one here).
        model.addAttribute("dataTypeLabels", FieldDataTypes.labelsWithout(
                com.hnp.backendofflinefirst.domain.CalculationSpec.DATA_TYPE));
        model.addAttribute("lookupLists", lookupListService.findAllForPicker());
        // The state-gate operators, one list shared with the class field editor. The gate's
        // candidate parameters are the rows themselves, so they need no attribute of their own.
        model.addAttribute("gateOperatorLabels", FieldGateOperators.labels());
        model.addAttribute("instructionEditor", true);
        model.addAttribute("canManage", may("POST:/asset-entries/{id}"));
        List<com.hnp.backendofflinefirst.entity.InstructionBlock> assetTexts =
                instructionBlockService.active(com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_ASSET, id);
        model.addAttribute("instructionBlocks", assetTexts);
        // An asset's texts are placed among its class's parameters and shown with the class's own
        // texts (InstructionBlockService.freezeForRound), so the preview lists both.
        if (asset.getClassId() != null) {
            InstructionBlockEditor.putPlacement(model, fieldDefinitionRepository.findByClassId(asset.getClassId()).stream()
                    .filter(f -> !f.isDeleted())
                    .map(f -> com.hnp.backendofflinefirst.domain.FormLayout.Anchor.of(f.getOrder(), f.getLabel()))
                    .toList(),
                    instructionBlockService.active(com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_CLASS, asset.getClassId()),
                    assetTexts);
        } else {
            InstructionBlockEditor.putPlacement(model, List.of(), List.of(), assetTexts);
        }
        model.addAttribute("questionsBasePath", "/asset-entries/" + id + "/parameters");
        return "asset-entry-parameters";
    }

    @PostMapping("/{id}/parameters/instructions")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}')")
    public String addInstruction(@PathVariable Long id,
                                 @RequestParam String body,
                                 @RequestParam(required = false) String order,
                                 RedirectAttributes ra) {
        assetAccessService.requireVisible(id);
        return instructionBlockEditor.add(
                com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_ASSET, id, body, order,
                "/asset-entries/" + id + "/parameters", ra);
    }

    @PostMapping("/{id}/parameters/instructions/{blockId}")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}')")
    public String updateInstruction(@PathVariable Long id,
                                    @PathVariable Long blockId,
                                    @RequestParam String body,
                                    @RequestParam(required = false) String order,
                                    RedirectAttributes ra) {
        assetAccessService.requireVisible(id);
        return instructionBlockEditor.update(
                com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_ASSET, id, blockId, body, order,
                "/asset-entries/" + id + "/parameters", ra);
    }

    @PostMapping("/{id}/parameters/instructions/{blockId}/retire")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}')")
    public String retireInstruction(@PathVariable Long id,
                                    @PathVariable Long blockId,
                                    RedirectAttributes ra) {
        assetAccessService.requireVisible(id);
        return instructionBlockEditor.retire(
                com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_ASSET, id, blockId,
                "/asset-entries/" + id + "/parameters", ra);
    }

    private static boolean may(String authority) {
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    @PostMapping("/{id}/parameters")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}')")
    public String saveParameters(@PathVariable Long id,
                                  @ModelAttribute AssetFieldOverrideForm form,
                                  RedirectAttributes ra) {
        try {
            assetAccessService.requireVisible(id);
            fieldOverrideService.save(id, form.source(), form.toOverrides());
            ra.addFlashAttribute("successMessage", FaMessages.assetParametersSaved());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/asset-entries/" + id + "/parameters";
        }
        return "redirect:/asset-entries/" + id + "/parameters";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            assetAccessService.requireVisible(id);
            deleteService.deleteAssetEntry(id);
            ra.addFlashAttribute("successMessage", FaMessages.assetDeleted());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/asset-entries";
    }

    @PostMapping("/delete-bulk")
    @PreAuthorize("hasAuthority('POST:/asset-entries/{id}/delete')")
    public String deleteBulk(@RequestParam(required = false) List<Long> ids,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page,
                             RedirectAttributes ra) {
        WebBulkDeleteSupport.applyResult(deleteService.deleteAssetEntries(ids), ra, "دارایی");
        return WebBulkDeleteSupport.listRedirect("/asset-entries", q, page);
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('POST:/asset-entries/import')")
    public String importExcel(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importAssetEntries(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/asset-entries";
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/asset-entries')")
    public void export(@RequestParam(required = false) String q,
                       @RequestParam(required = false) Long classId,
                       @RequestParam(required = false) String alarm,
                       @RequestParam(required = false) String own,
                       HttpServletResponse response) throws IOException {
        excelExportService.exportAssetEntries(WebListSupport.searchTerm(q), classId, "live".equals(alarm),
                com.hnp.backendofflinefirst.domain.AssetOwnSettingFilter.parse(own), response);
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('GET:/asset-entries/import-template')")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"asset-entries-template.xlsx\"");
        try (var wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("asset-entries");
            var header = sheet.createRow(0);
            String[] cols = {"assetCode", "assetName", "assetNameFa", "nfcTagId", "nfcSerial", "subFunctionCode", "className", "active"};
            for (int i = 0; i < cols.length; i++) header.createCell(i).setCellValue(cols[i]);
            wb.write(response.getOutputStream());
        }
    }
}
