package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.dto.ImportResult;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.MainFunction;
import com.hnp.backendofflinefirst.repository.MainFunctionRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.ExcelExportService;
import com.hnp.backendofflinefirst.service.ExcelImportService;
import com.hnp.backendofflinefirst.service.MasterDataDeleteService;
import com.hnp.backendofflinefirst.service.MasterDataOptionsService;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.List;

import com.hnp.backendofflinefirst.service.MasterDataScopeService;

@Controller
@RequestMapping("/main-functions")
@RequiredArgsConstructor
public class MainFunctionWebController {

    private final MainFunctionRepository mainFunctionRepository;
    private final MasterDataScopeService masterDataScopeService;
    private final AssetHierarchyService hierarchyService;
    private final ExcelImportService excelImportService;
    private final ExcelExportService excelExportService;
    private final MasterDataDeleteService deleteService;
    private final MasterDataOptionsService masterDataOptionsService;
    private final ReferenceLabelService referenceLabelService;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/main-functions')")
    public String list(@RequestParam(required = false) Long editId,
                       @RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Pageable pageable = WebListSupport.pageable(page, pageSize);
        // Scoped, not raw. For a plant-wide caller this is the identical query the page
        // always ran; for a unit-scoped one it narrows instead of handing over the whole
        // plant's hierarchy. Nobody is unit-scoped here today — security.md F1 — and that is
        // the point: the filter has to exist before the permission is granted, not after.
        var result = masterDataScopeService.findVisibleMainFunctions(q, pageable);
        model.addAttribute("activePage", "main-functions");
        model.addAttribute("mainFunctions", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        // The worst N+1 measured anywhere in the panel: ~250 queries a page, and the table holds
        // 1143 rows, so raising the page size would have raised the query count with it.
        model.addAttribute("parentLabels",
                referenceLabelService.parentLabelsForMainFunctions(result.getContent()));
        if (editId != null) {
            mainFunctionRepository.findById(editId).ifPresent(e -> {
                model.addAttribute("editEntity", e);
                model.addAttribute("selectedParent",
                        masterDataOptionsService.hierarchyParentOption(directParentRef(e)));
            });
        }
        return "main-functions";
    }

    @GetMapping("/options/parents")
    @PreAuthorize("hasAuthority('GET:/main-functions')")
    @ResponseBody
    public List<SelectOptionDto> parentOptions(@RequestParam(required = false) String q,
                                               @RequestParam(defaultValue = "30") int limit) {
        return masterDataOptionsService.searchMainFunctionParents(q, limit);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/main-functions')")
    public String create(@ModelAttribute MainFunction form,
                         @RequestParam(required = false) String parentRef, RedirectAttributes ra) {
        long now = System.currentTimeMillis();
        form.setCreatedAt(now);
        form.setUpdatedAt(now);
        applyParent(form, parentRef);
        masterDataScopeService.requireNewMainFunction(null, form.getParentId());
        masterDataScopeService.requireNewPlantSystem(null, form.getSystemId());
        masterDataScopeService.requireNewLocation(null, form.getLocationId());
        hierarchyService.saveMainFunction(form);
        ra.addFlashAttribute("successMessage", FaMessages.mainFunctionCreated());
        return "redirect:/main-functions";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/main-functions/{id}')")
    public String update(@PathVariable Long id, @ModelAttribute MainFunction form,
                         @RequestParam(required = false) String parentRef, RedirectAttributes ra) {
        // Object-level check. @PreAuthorize proves the caller may edit *a*
        // record of this kind; only this proves they may edit *this* one.
        // security.md F1.
        masterDataScopeService.requireVisibleMainFunction(id);
        mainFunctionRepository.findById(id).ifPresent(e -> {
            Long priorSystemId = e.getSystemId();
            Long priorLocationId = e.getLocationId();
            Long priorParentId = e.getParentId();
            e.setCode(form.getCode());
            e.setName(form.getName());
            e.setNameFa(form.getNameFa());
            applyParent(e, parentRef);
            masterDataScopeService.requireNewMainFunction(priorParentId, e.getParentId());
            masterDataScopeService.requireNewPlantSystem(priorSystemId, e.getSystemId());
            masterDataScopeService.requireNewLocation(priorLocationId, e.getLocationId());
            e.setUpdatedAt(System.currentTimeMillis());
            hierarchyService.saveMainFunction(e, priorSystemId, priorLocationId, priorParentId);
        });
        ra.addFlashAttribute("successMessage", FaMessages.mainFunctionUpdated());
        return "redirect:/main-functions";
    }

    private static String directParentRef(MainFunction e) {
        if (e.getParentId() != null) return "mainFunction:" + e.getParentId();
        if (e.getSystemId() != null) return "system:" + e.getSystemId();
        if (e.getLocationId() != null) return "location:" + e.getLocationId();
        return "";
    }

    /** parentRef is "type:id" (mainFunction|system|location); fills the ancestry chain. */
    private void applyParent(MainFunction mf, String parentRef) {
        String type = null;
        Long id = null;
        if (parentRef != null && parentRef.contains(":")) {
            int i = parentRef.indexOf(':');
            type = parentRef.substring(0, i);
            String idStr = parentRef.substring(i + 1);
            if (!idStr.isBlank()) id = Long.valueOf(idStr);
        }
        hierarchyService.applyMainFunctionParent(mf, type, id);
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/main-functions/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            // Object-level check. @PreAuthorize proves the caller may edit *a*
            // record of this kind; only this proves they may edit *this* one.
            // security.md F1.
            masterDataScopeService.requireVisibleMainFunction(id);
            deleteService.deleteMainFunction(id);
            ra.addFlashAttribute("successMessage", FaMessages.mainFunctionDeleted());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/main-functions";
    }

    @PostMapping("/delete-bulk")
    @PreAuthorize("hasAuthority('POST:/main-functions/{id}/delete')")
    public String deleteBulk(@RequestParam(required = false) List<Long> ids,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page,
                             RedirectAttributes ra) {
        // All of them or none: a bulk delete that quietly skipped the out-of-scope
        // ids would report success for work it did not do.
        masterDataScopeService.requireVisibleMainFunctions(ids);
        WebBulkDeleteSupport.applyResult(deleteService.deleteMainFunctions(ids), ra, "تابع اصلی");
        return WebBulkDeleteSupport.listRedirect("/main-functions", q, page);
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('POST:/main-functions/import')")
    public String importExcel(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importMainFunctions(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/main-functions";
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/main-functions')")
    public void export(HttpServletResponse response) throws IOException {
        excelExportService.exportMainFunctions(response);
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('GET:/main-functions/import-template')")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"main-functions-template.xlsx\"");
        try (var wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("main-functions");
            var header = sheet.createRow(0);
            String[] cols = {"code", "name", "nameFa", "parentMainFunctionCode", "systemCode", "locationCode"};
            for (int i = 0; i < cols.length; i++) header.createCell(i).setCellValue(cols[i]);
            wb.write(response.getOutputStream());
        }
    }
}
