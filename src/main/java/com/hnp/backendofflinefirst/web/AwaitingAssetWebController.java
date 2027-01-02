package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.AwaitingAssets;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AssetIdentificationService;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FormFilingLabels;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** «منتظر شناسایی تجهیز» (V92): filings whose equipment nobody has recognised, and naming it. */
@Controller
@RequestMapping("/form-submissions")
@RequiredArgsConstructor
public class AwaitingAssetWebController {

    private static final int MAX_OPTIONS = 30;

    private final AssetIdentificationService identification;
    private final FormFilingLabels formLabels;
    private final ReferenceLabelService labels;
    private final ListExportSupport exportSupport;

    public record Row(FormSubmission filing, String formTitle, String unit, String filer, List<AwaitingAssets.Place> places) {
        public String written() {
            return places.stream().map(place -> place.label() + ": " + place.raw()).collect(Collectors.joining("، "));
        }
    }

    @GetMapping("/awaiting-assets")
    @PreAuthorize("hasAuthority('GET:/form-submissions/awaiting-assets')")
    public String list(@RequestParam(defaultValue = "0") int page, @RequestParam(required = false) Integer size, Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Page<FormSubmission> result = identification.findVisible(WebListSupport.unsortedPageable(page, pageSize));
        model.addAttribute("activePage", "awaiting-assets");
        model.addAttribute("rows", rows(result.getContent()));
        WebListSupport.addPagination(model, result, null, page, pageSize);
        return "awaiting-assets";
    }

    @GetMapping("/awaiting-assets/export")
    @PreAuthorize("hasAuthority('GET:/form-submissions/awaiting-assets')")
    public void export(HttpServletResponse response) throws IOException {
        exportSupport.write(response, "awaiting-assets-export.xlsx", "awaiting-assets",
                new String[]{"شناسه", "فرم", "واحد", "ثبت‌کننده", "زمان ثبت نهایی", "نوشته‌شده در فرم"},
                ListExportSupport.rows(rows(identification.findVisible(exportSupport.unsorted()).getContent()), row -> new Object[]{
                        row.filing().getId(), row.formTitle(), row.unit(), row.filer(),
                        exportSupport.date(row.filing().getSubmittedAt()), row.written()}));
    }

    private List<Row> rows(List<FormSubmission> filings) {
        Map<Long, String> titles = formLabels.titlesByDefinition(filings.stream().map(FormSubmission::getFormDefinitionId).toList());
        Map<Long, String> units = labels.operationalUnitLabelsFor(
                filings.stream().map(FormSubmission::getSubjectUnitId).filter(Objects::nonNull).collect(Collectors.toSet()));
        Map<Long, String> filers = new HashMap<>();
        return filings.stream().map(filing -> new Row(filing, titles.get(filing.getFormDefinitionId()), units.get(filing.getSubjectUnitId()),
                filing.getReportedByUserId() == null ? null : filers.computeIfAbsent(filing.getReportedByUserId(), labels::userDisplayName),
                identification.places(filing))).toList();
    }

    /** The picker beside an unrecognised answer: serves only that box, so it asks for the same right (security.md §4). */
    @GetMapping("/{id}/identify-asset/options")
    @PreAuthorize("hasAuthority('POST:/form-submissions/{id}/identify-asset')")
    @ResponseBody
    public ResponseEntity<List<SelectOptionDto>> options(@PathVariable Long id, @RequestParam String place, @RequestParam(required = false) String q) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(identification.search(SecurityUtils.currentUserId(), id, place, q, MAX_OPTIONS).stream()
                        .map(hit -> SelectOptionDto.of(String.valueOf(hit.assetId()),
                                hit.label() == null || hit.label().equals(hit.code()) ? hit.code() : hit.code() + " — " + hit.label())).toList());
    }

    @PostMapping("/{id}/identify-asset")
    @PreAuthorize("hasAuthority('POST:/form-submissions/{id}/identify-asset')")
    public String identify(@PathVariable Long id, @RequestParam String place, @RequestParam(required = false) Long assetId,
                           @RequestParam(required = false) Long expectedUpdatedAt, RedirectAttributes ra) {
        try {
            identification.identify(SecurityUtils.currentUserId(), id, place, assetId, expectedUpdatedAt);
            ra.addFlashAttribute("successMessage", "تجهیز این فرم ثبت شد و نیاز نگهداری و آلارم‌های آن دوباره بررسی شد.");
        } catch (IllegalArgumentException | IllegalStateException | AccessDeniedException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/form-submissions/" + id;
    }
}
