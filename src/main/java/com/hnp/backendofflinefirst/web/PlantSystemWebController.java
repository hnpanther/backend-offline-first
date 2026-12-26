package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.dto.ImportResult;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.PlantSystem;
import com.hnp.backendofflinefirst.repository.PlantSystemRepository;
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
@RequestMapping("/plant-systems")
@RequiredArgsConstructor
public class PlantSystemWebController {

    private final PlantSystemRepository plantSystemRepository;
    private final MasterDataScopeService masterDataScopeService;
    private final AssetHierarchyService hierarchyService;
    private final ExcelImportService excelImportService;
    private final ExcelExportService excelExportService;
    private final MasterDataDeleteService deleteService;
    private final MasterDataOptionsService masterDataOptionsService;
    private final ReferenceLabelService referenceLabelService;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/plant-systems')")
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
        var result = masterDataScopeService.findVisiblePlantSystems(q, pageable);
        model.addAttribute("activePage", "plant-systems");
        model.addAttribute("plantSystems", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        // Two label columns, two different formats — see ReferenceLabelBatchEquivalenceTest.
        model.addAttribute("parentSystemLabels",
                referenceLabelService.parentSystemLabelsForPlantSystems(result.getContent()));
        model.addAttribute("locationLabels",
                referenceLabelService.locationLabelsForPlantSystems(result.getContent()));
        if (editId != null) {
            plantSystemRepository.findById(editId).ifPresent(e -> {
                model.addAttribute("editEntity", e);
                if (e.getParentId() != null) {
                    model.addAttribute("selectedParentSystem",
                            masterDataOptionsService.plantSystemOption(e.getParentId()));
                }
                if (e.getLocationId() != null) {
                    model.addAttribute("selectedLocation",
                            masterDataOptionsService.locationOption(e.getLocationId()));
                }
            });
        }
        return "plant-systems";
    }

    @GetMapping("/options/plant-systems")
    @PreAuthorize("hasAuthority('GET:/plant-systems')")
    @ResponseBody
    public List<SelectOptionDto> plantSystemOptions(@RequestParam(required = false) String q,
                                                    @RequestParam(defaultValue = "30") int limit) {
        return masterDataOptionsService.searchPlantSystems(q, limit);
    }

    @GetMapping("/options/locations")
    @PreAuthorize("hasAuthority('GET:/plant-systems')")
    @ResponseBody
    public List<SelectOptionDto> locationOptions(@RequestParam(required = false) String q,
                                                 @RequestParam(defaultValue = "30") int limit) {
        return masterDataOptionsService.searchLocations(q, limit);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/plant-systems')")
    public String create(@ModelAttribute PlantSystem form, RedirectAttributes ra) {
        long now = System.currentTimeMillis();
        form.setCreatedAt(now);
        form.setUpdatedAt(now);
        masterDataScopeService.requireNewPlantSystem(null, form.getParentId());
        masterDataScopeService.requireNewLocation(null, form.getLocationId());
        hierarchyService.savePlantSystem(form);
        ra.addFlashAttribute("successMessage", FaMessages.systemCreated());
        return "redirect:/plant-systems";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/plant-systems/{id}')")
    public String update(@PathVariable Long id, @ModelAttribute PlantSystem form, RedirectAttributes ra) {
        // Object-level check. @PreAuthorize proves the caller may edit *a*
        // record of this kind; only this proves they may edit *this* one.
        // security.md F1.
        masterDataScopeService.requireVisiblePlantSystem(id);
        plantSystemRepository.findById(id).ifPresent(e -> {
            Long priorLocationId = e.getLocationId();
            Long priorParentId = e.getParentId();
            masterDataScopeService.requireNewPlantSystem(priorParentId, form.getParentId());
            masterDataScopeService.requireNewLocation(priorLocationId, form.getLocationId());
            e.setCode(form.getCode());
            e.setName(form.getName());
            e.setNameFa(form.getNameFa());
            e.setParentId(form.getParentId());
            e.setLocationId(form.getLocationId());
            e.setUpdatedAt(System.currentTimeMillis());
            hierarchyService.savePlantSystem(e, priorLocationId, priorParentId);
        });
        ra.addFlashAttribute("successMessage", FaMessages.systemUpdated());
        return "redirect:/plant-systems";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/plant-systems/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            // Object-level check. @PreAuthorize proves the caller may edit *a*
            // record of this kind; only this proves they may edit *this* one.
            // security.md F1.
            masterDataScopeService.requireVisiblePlantSystem(id);
            deleteService.deletePlantSystem(id);
            ra.addFlashAttribute("successMessage", FaMessages.systemDeleted());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/plant-systems";
    }

    @PostMapping("/delete-bulk")
    @PreAuthorize("hasAuthority('POST:/plant-systems/{id}/delete')")
    public String deleteBulk(@RequestParam(required = false) List<Long> ids,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page,
                             RedirectAttributes ra) {
        // All of them or none: a bulk delete that quietly skipped the out-of-scope
        // ids would report success for work it did not do.
        masterDataScopeService.requireVisiblePlantSystems(ids);
        WebBulkDeleteSupport.applyResult(deleteService.deletePlantSystems(ids), ra, "سیستم");
        return WebBulkDeleteSupport.listRedirect("/plant-systems", q, page);
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('POST:/plant-systems/import')")
    public String importExcel(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importPlantSystems(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/plant-systems";
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/plant-systems')")
    public void export(HttpServletResponse response) throws IOException {
        excelExportService.exportPlantSystems(response);
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('GET:/plant-systems/import-template')")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"plant-systems-template.xlsx\"");
        try (var wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("plant-systems");
            var header = sheet.createRow(0);
            String[] cols = {"code", "name", "nameFa", "parentSystemCode", "locationCode"};
            for (int i = 0; i < cols.length; i++) header.createCell(i).setCellValue(cols[i]);
            wb.write(response.getOutputStream());
        }
    }
}
