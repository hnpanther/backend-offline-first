package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;
import com.hnp.backendofflinefirst.dto.ImportResult;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.repository.UserRepository.UserLabel;
import com.hnp.backendofflinefirst.service.ExcelExportService;
import com.hnp.backendofflinefirst.service.ExcelImportService;
import com.hnp.backendofflinefirst.service.MasterDataOptionsService;
import com.hnp.backendofflinefirst.service.OperationalUnitService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.ui.ImportWebSupport;
import com.hnp.backendofflinefirst.ui.WebBulkDeleteSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import com.hnp.backendofflinefirst.util.UserPickerHelper;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/operational-units")
@RequiredArgsConstructor
public class OperationalUnitWebController {

    /** One supervisor in the list's column, marked when a main one. */
    public record SupervisorName(String name, boolean primary) {}

    private final OperationalUnitService operationalUnitService;
    private final OperationalUnitRepository operationalUnitRepository;
    private final UserRepository userRepository;
    private final MasterDataOptionsService masterDataOptionsService;
    private final ExcelImportService excelImportService;
    private final ExcelExportService excelExportService;
    private final ReferenceLabelService referenceLabelService;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/operational-units')")
    public String list(@RequestParam(required = false) Long editId,
                       @RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Pageable pageable = WebListSupport.pageable(page, pageSize);
        var result = WebListSupport.pagedList(q, pageable,
                operationalUnitRepository::findAll,
                operationalUnitRepository::search);
        model.addAttribute("activePage", "operational-units");

        List<OperationalUnit> units = result.getContent();

        Map<Long, String> unitNameById = units.stream()
                .collect(Collectors.toMap(OperationalUnit::getId,
                        u -> u.getName() != null ? u.getName() : u.getCode()));
        // Two queries for the whole page rather than two per row. See
        // OperationalUnitService.supervisorIdsByUnit for what this replaced and why it mattered.
        List<Long> pageUnitIds = units.stream().map(OperationalUnit::getId).toList();
        Map<Long, List<UnitSupervisor>> supervisorsByUnit = operationalUnitService.supervisorsByUnit(pageUnitIds);
        Map<Long, List<Long>> operatorIdsByUnit = operationalUnitService.operatorIdsByUnit(pageUnitIds);

        // Only the people this page names (issue R-69): the directory grows with the plant.
        Set<Long> namedIds = new HashSet<>();
        supervisorsByUnit.values().forEach(links -> links.forEach(link -> namedIds.add(link.getUserId())));
        operatorIdsByUnit.values().forEach(namedIds::addAll);
        Map<Long, String> userNameById = labels(namedIds).stream()
                .collect(Collectors.toMap(UserLabel::id, UserLabel::label));

        Map<Long, List<SupervisorName>> supervisorNamesByUnit = new HashMap<>();
        Map<Long, List<String>> operatorNamesByUnit = new HashMap<>();
        for (OperationalUnit unit : units) {
            supervisorNamesByUnit.put(unit.getId(), supervisorsByUnit.getOrDefault(unit.getId(), List.of()).stream()
                    .map(link -> new SupervisorName(
                            userNameById.getOrDefault(link.getUserId(), String.valueOf(link.getUserId())), link.isPrimary()))
                    .toList());
            operatorNamesByUnit.put(unit.getId(), operationalUnitService.formatUserNames(
                    operatorIdsByUnit.getOrDefault(unit.getId(), List.of()), userNameById));
        }

        model.addAttribute("units", units);
        // The parent column was the last per-row findById left on this page; supervisors and
        // operators were batched already, above.
        model.addAttribute("parentLabels", referenceLabelService.parentLabelsForOperationalUnits(units));
        model.addAttribute("userPickerItems", List.of());
        model.addAttribute("unitNameById", unitNameById);
        model.addAttribute("supervisorNamesByUnit", supervisorNamesByUnit);
        model.addAttribute("operatorNamesByUnit", operatorNamesByUnit);
        WebListSupport.addPagination(model, result, q, page, pageSize);

        if (editId != null) {
            operationalUnitRepository.findById(editId).ifPresent(u -> {
                List<Long> primaryIds = operationalUnitService.primarySupervisorIds(u.getId());
                // Two lists that share nobody: a main supervisor is shown among the main ones only.
                List<Long> supervisorIds = operationalUnitService.getSupervisorIds(u.getId()).stream()
                        .filter(userId -> !primaryIds.contains(userId)).toList();
                List<Long> operatorIds = operationalUnitService.getOperatorIds(u.getId());
                model.addAttribute("editEntity", u);
                // The people already chosen, active or not: the search may never show them.
                Set<Long> chosen = new HashSet<>(primaryIds);
                chosen.addAll(supervisorIds);
                chosen.addAll(operatorIds);
                model.addAttribute("userPickerItems", UserPickerHelper.toPickerItems(labels(chosen)));
                model.addAttribute("editSupervisorCsv", UserPickerHelper.toCsv(supervisorIds));
                model.addAttribute("editOperatorCsv", UserPickerHelper.toCsv(operatorIds));
                model.addAttribute("editPrimarySupervisorCsv", UserPickerHelper.toCsv(primaryIds));
                // The remote parent picker needs the saved parent's label to render it preselected.
                model.addAttribute("editParentOption", u.getParentId() == null ? null
                        : masterDataOptionsService.operationalUnitOptionsByIds(List.of(u.getParentId()))
                                .stream().findFirst().orElse(null));
            });
        }
        return "operational-units";
    }

    private List<UserLabel> labels(Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : userRepository.findLabelsByIdIn(ids);
    }

    /** The people the unit's pickers offer. The same directory the page itself used to carry whole. */
    @GetMapping("/options/users")
    @PreAuthorize("hasAuthority('GET:/operational-units')")
    @ResponseBody
    public List<UserPickerHelper.Item> userOptions(@RequestParam(required = false) String q,
                                                   @RequestParam(defaultValue = "30") int limit) {
        String like = "%" + PersianSearchNormalizer.normalize(q).replaceAll("([!%_])", "!$1") + "%";
        return UserPickerHelper.toPickerItems(
                userRepository.searchLabels(like, PageRequest.of(0, Math.clamp(limit, 1, 100))));
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/operational-units')")
    public void export(HttpServletResponse response) throws IOException {
        excelExportService.exportOperationalUnits(response);
    }

    @PostMapping("/import")
    @PreAuthorize("hasAuthority('POST:/operational-units/import')")
    public String importExcel(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importOperationalUnits(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/operational-units";
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('GET:/operational-units/import-template')")
    public void downloadTemplate(HttpServletResponse response) throws IOException {
        ExcelUtils.writeTemplate(response, "operational-units-template.xlsx",
                new String[]{"code", "name", "parentCode"});
    }

    @PostMapping("/import-staff")
    @PreAuthorize("hasAuthority('POST:/operational-units/import-staff')")
    public String importStaff(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        try {
            ImportResult result = excelImportService.importUnitStaff(file);
            ImportWebSupport.applyImportResult(result, ra);
        } catch (Exception e) {
            ImportWebSupport.applyFileError(e, ra);
        }
        return "redirect:/operational-units";
    }

    @GetMapping("/import-staff-template")
    @PreAuthorize("hasAuthority('GET:/operational-units/import-staff-template')")
    public void downloadStaffTemplate(HttpServletResponse response) throws IOException {
        ExcelUtils.writeTemplate(response, "operational-units-staff-template.xlsx",
                new String[]{"unitCode", "roleType", "username"});
    }

    /**
     * Searchable parent picker. The form previously rendered {@code ${units}}, which is only the
     * current page of the list — with hundreds of units most parents were simply not offered.
     */
    @GetMapping("/options/parents")
    @PreAuthorize("hasAuthority('GET:/operational-units')")
    @ResponseBody
    public List<SelectOptionDto> parentOptions(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) Long excludeId,
                                               @RequestParam(defaultValue = "30") int limit) {
        return masterDataOptionsService.searchOperationalUnitParents(q, excludeId, limit);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/operational-units')")
    public String create(@ModelAttribute OperationalUnit unit,
                         @RequestParam(required = false) List<Long> supervisorIds,
                         @RequestParam(required = false) List<Long> operatorIds,
                         @RequestParam(required = false) List<Long> primarySupervisorIds,
                         RedirectAttributes ra) {
        try {
            operationalUnitService.create(unit, supervisorIds, operatorIds, primarySupervisorIds);
            ra.addFlashAttribute("successMessage", FaMessages.unitCreated());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/operational-units";
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/operational-units/{id}')")
    public String update(@PathVariable Long id,
                         @ModelAttribute OperationalUnit form,
                         @RequestParam(required = false) List<Long> supervisorIds,
                         @RequestParam(required = false) List<Long> operatorIds,
                         @RequestParam(required = false) List<Long> primarySupervisorIds,
                         @RequestParam(defaultValue = "false") boolean primarySupervisorsShown,
                         RedirectAttributes ra) {
        try {
            // An emptied picker posts nothing, exactly like a page opened before V84, which did
            // not have it. The marker tells them apart: without it the stored marks are kept.
            if (primarySupervisorsShown) {
                operationalUnitService.update(id, form, supervisorIds, operatorIds,
                        primarySupervisorIds == null ? List.of() : primarySupervisorIds);
            } else {
                operationalUnitService.update(id, form, supervisorIds, operatorIds);
            }
            ra.addFlashAttribute("successMessage", FaMessages.unitUpdated());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/operational-units";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasAuthority('POST:/operational-units/{id}/delete')")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            operationalUnitService.delete(id);
            ra.addFlashAttribute("successMessage", FaMessages.unitDeleted());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/operational-units";
    }

    /**
     * Same permission as the single-row delete, deliberately: this deletes the same rows under
     * the same guards, so a separate authority would be a second thing to grant that means the
     * same thing — and one of the two would eventually be granted without the other.
     */
    @PostMapping("/delete-bulk")
    @PreAuthorize("hasAuthority('POST:/operational-units/{id}/delete')")
    public String deleteBulk(@RequestParam(required = false) List<Long> ids,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page,
                             RedirectAttributes ra) {
        WebBulkDeleteSupport.applyResult(operationalUnitService.deleteAll(ids), ra, "واحد عملیاتی");
        return WebBulkDeleteSupport.listRedirect("/operational-units", q, page);
    }
}
