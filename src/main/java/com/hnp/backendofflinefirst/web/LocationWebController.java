package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.dto.ImportResult;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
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
import java.util.Map;
import java.util.stream.Collectors;

/** Web CRUD for locations — each action guarded by a separate permission. */
import com.hnp.backendofflinefirst.service.MasterDataScopeService;

@Controller
@RequestMapping("/locations")
@RequiredArgsConstructor
public class LocationWebController {

    private final LocationRepository locationRepository;
    private final MasterDataScopeService masterDataScopeService;
    private final OperationalUnitRepository operationalUnitRepository;
    private final AssetHierarchyService hierarchyService;
    private final ExcelImportService excelImportService;
    private final ExcelExportService excelExportService;
    private final MasterDataDeleteService deleteService;
    private final MasterDataOptionsService masterDataOptionsService;
    private final ReferenceLabelService referenceLabelService;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/locations')")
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
        var result = masterDataScopeService.findVisibleLocations(q, pageable);
        model.addAttribute("activePage", "locations");
        model.addAttribute("locations", result.getContent());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        model.addAttribute("operationalUnits", operationalUnitRepository.findAllByOrderByIdDesc());
        model.addAttribute("unitNameById", buildUnitNameMap());
        var unitIdsByLocationId = hierarchyService.unitIdsByLocationId(
                result.getContent().stream().map(Location::getId).toList());
        model.addAttribute("unitIdsByLocationId", unitIdsByLocationId);
        // Two maps instead of two findById per row. Keyed by the row's own id, which is never
        // null — SpEL throws on a null map index rather than yielding null (AGENTS.md).
        model.addAttribute("parentLabels", referenceLabelService.parentLabelsForLocations(result.getContent()));
        model.addAttribute("unitLabels", referenceLabelService.operationalUnitLabelsFor(
                unitIdsByLocationId.values().stream().flatMap(java.util.List::stream).toList()));
        if (editId != null) {
            locationRepository.findById(editId).ifPresent(e -> {
                model.addAttribute("editEntity", e);
                List<Long> unitIds = hierarchyService.unitIdsForLocation(e.getId());
                model.addAttribute("editEntityUnitIds", unitIds);
                model.addAttribute("editEntityUnitOptions",
                        masterDataOptionsService.operationalUnitOptionsByIds(unitIds));
            });
        }
        return "locations";
    }

    /** Searchable unit picker for the location form — ~100 units, so never dumped in full. */
    @GetMapping("/options/operational-units")
    @PreAuthorize("hasAuthority('GET:/locations')")
    @ResponseBody
    public List<SelectOptionDto> operationalUnitOptions(@RequestParam(required = false) String q,
                                                        @RequestParam(defaultValue = "30") int limit) {
        return masterDataOptionsService.searchOperationalUnits(q, limit);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/locations')")
    public String create(@ModelAttribute Location location,
                         @RequestParam(required = false) List<Long> unitIds,
                         RedirectAttributes ra) {
        long now = System.currentTimeMillis();
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        masterDataScopeService.requireNewLocation(null, location.getParentId());
        masterDataScopeService.requireOwnUnitChanges(null, unitIds);
        hierarchyService.saveLocation(location, unitIds);
        ra.addFlashAttribute("successMessage", FaMessages.locationCreated());
        return "redirect:/locations";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/locations/{id}')")
    public String update(@PathVariable Long id, @ModelAttribute Location form,
                         @RequestParam(required = false) List<Long> unitIds,
                         RedirectAttributes ra) {
        // Object-level check. @PreAuthorize proves the caller may edit *a*
        // record of this kind; only this proves they may edit *this* one.
        // security.md F1.
        masterDataScopeService.requireVisibleLocation(id);
        locationRepository.findById(id).ifPresent(e -> {
            e.setCode(form.getCode());
            e.setName(form.getName());
            e.setNameFa(form.getNameFa());
            masterDataScopeService.requireNewLocation(e.getParentId(), form.getParentId());
            masterDataScopeService.requireOwnUnitChanges(id, unitIds);
            e.setParentId(form.getParentId());
            e.setUpdatedAt(System.currentTimeMillis());
            hierarchyService.saveLocation(e, unitIds);
        });
        ra.addFlashAttribute("successMessage", FaMessages.locationUpdated());
        return "redirect:/locations";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/locations/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            // Object-level check. @PreAuthorize proves the caller may edit *a*
            // record of this kind; only this proves they may edit *this* one.
            // security.md F1.
            masterDataScopeService.requireVisibleLocation(id);
            deleteService.deleteLocation(id);
            ra.addFlashAttribute("successMessage", FaMessages.locationDeleted());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/locations";
    }

    @PostMapping("/delete-bulk")
    @PreAuthorize("hasAuthority('POST:/locations/{id}/delete')")
    public String deleteBulk(@RequestParam(required = false) List<Long> ids,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page,
                             RedirectAttributes ra) {
        // All of them or none: a bulk delete that quietly skipped the out-of-scope
        // ids would report success for work it did not do.
        masterDataScopeService.requireVisibleLocations(ids);
        WebBulkDeleteSupport.applyResult(deleteService.deleteLocations(ids), ra, "مکان");
        return WebBulkDeleteSupport.listRedirect("/locations", q, page);
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('POST:/locations/import')")
    public String importExcel(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importLocations(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/locations";
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/locations')")
    public void export(HttpServletResponse response) throws IOException {
        excelExportService.exportLocations(response);
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('GET:/locations/import-template')")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=\"locations-template.xlsx\"");
        try (var wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("locations");
            var header = sheet.createRow(0);
            // Operational units are not part of this sheet — a location may be owned by
            // several units and that link is managed from the location form.
            String[] cols = {"code", "name", "nameFa", "parentCode"};
            for (int i = 0; i < cols.length; i++) header.createCell(i).setCellValue(cols[i]);
            wb.write(response.getOutputStream());
        }
    }

    private Map<Long, String> buildUnitNameMap() {
        return operationalUnitRepository.findAllByOrderByIdDesc().stream()
                .collect(Collectors.toMap(OperationalUnit::getId,
                        u -> u.getName() != null ? u.getName() : u.getCode()));
    }
}
