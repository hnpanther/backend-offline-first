package com.hnp.backendofflinefirst.web.printing;

import com.hnp.backendofflinefirst.printing.PrintProperties;
import com.hnp.backendofflinefirst.printing.domain.PrintFormatKind;
import com.hnp.backendofflinefirst.printing.domain.PrintOwner;
import com.hnp.backendofflinefirst.printing.domain.PrintOwnerType;
import com.hnp.backendofflinefirst.printing.entity.PrintFormat;
import com.hnp.backendofflinefirst.printing.entity.PrintFormatVersion;
import com.hnp.backendofflinefirst.printing.service.LetterheadService;
import com.hnp.backendofflinefirst.printing.service.PrintFormatService;
import com.hnp.backendofflinefirst.printing.service.PrintOwnerService;
import com.hnp.backendofflinefirst.printing.service.PrintService;
import com.hnp.backendofflinefirst.printing.word.StarterTemplate;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * «فرمت‌های چاپ» of one owner. The authorities only let a request in; whether this person may edit this
 * form or template, in this unit, is {@link PrintOwnerService#requireManageable}'s answer on every route.
 */
@Controller
@RequiredArgsConstructor
@ConditionalOnProperty("app.print.enabled")
@PreAuthorize("hasAnyAuthority('POST:/forms/{id}','POST:/log-sheet-templates/{id}','POST:/settings')")
public class PrintFormatWebController {

    private final PrintProperties properties;
    private final PrintFormatService formats;
    private final PrintOwnerService owners;
    private final PrintService print;
    private final LetterheadService letterhead;
    private final ListExportSupport exportSupport;

    @GetMapping("/print-formats")
    public String page(@RequestParam String ownerType, @RequestParam(required = false) Long ownerId, Model model) {
        PrintOwner owner = owner(ownerType, ownerId);
        String name = owners.requireManageable(owner);
        List<PrintFormatService.Managed> managed = formats.manage(owner);
        model.addAttribute("activePage", switch (owner.type()) {
            case FORM -> "forms";
            case TEMPLATE -> "log-sheet-templates";
            case CUSTOM_SHEET -> "settings";
        });
        model.addAttribute("owner", owner);
        model.addAttribute("ownerName", name);
        model.addAttribute("backUrl", backUrl(owner));
        model.addAttribute("formats", managed);
        model.addAttribute("hasStandard", managed.stream().anyMatch(format -> !format.word()));
        model.addAttribute("guide", owners.catalog(owner).guide());
        model.addAttribute("newestRecord", owners.newestRecord(owner).orElse(null));
        model.addAttribute("maxTemplateMb", Math.max(1, properties.getMaxTemplateBytes() / (1024 * 1024)));
        model.addAttribute("letterheadEditable", letterhead.editable());
        model.addAttribute("organisationName", letterhead.name());
        model.addAttribute("hasLogo", letterhead.hasLogo());
        return "print-formats";
    }

    @GetMapping("/print-formats/export")
    public void export(@RequestParam String ownerType, @RequestParam(required = false) Long ownerId,
                       HttpServletResponse response) throws IOException {
        PrintOwner owner = owner(ownerType, ownerId);
        String name = owners.requireManageable(owner);
        List<Object[]> rows = new ArrayList<>();
        for (PrintFormatService.Managed format : formats.manage(owner)) {
            for (PrintFormatVersion version : format.versions()) {
                rows.add(new Object[]{format.format().getId(), owner.type().labelFa() + ": " + name, format.format().getName(),
                        format.word() ? "قالب ورد" : "استاندارد", ListExportSupport.yesNo(format.format().getActive()),
                        version.getVersionNo(), exportSupport.date(version.getEffectiveFrom()), version.getDocumentCode(),
                        version.getDocumentRevision(), version.getFileName(), exportSupport.date(version.getCreatedAt())});
            }
        }
        exportSupport.write(response, "print-formats-export.xlsx", "print-formats", new String[]{"شناسه", "مالک", "نام", "نوع",
                "فعال", "نسخه", "معتبر از", "کد سند", "بازنگری", "فایل", "ثبت نسخه"}, ListExportSupport.rows(exportSupport.capped(rows), row -> row));
    }

    @PostMapping("/print-formats/standard")
    public String createStandard(@RequestParam String ownerType, @RequestParam(required = false) Long ownerId,
                                 @RequestParam String name, SettingsForm settings, RedirectAttributes ra) {
        PrintOwner owner = owner(ownerType, ownerId);
        return change(owner, ra, () -> {
            formats.createStandard(owner, name, settings.toSettings(false));
            return List.of();
        }, "فرمت چاپ استاندارد فعال شد.");
    }

    @PostMapping("/print-formats/word")
    public String createWord(@RequestParam String ownerType, @RequestParam(required = false) Long ownerId,
                             @RequestParam String name, SettingsForm settings,
                             @RequestParam("file") MultipartFile file, RedirectAttributes ra) throws IOException {
        PrintOwner owner = owner(ownerType, ownerId);
        byte[] content = read(file, formats.maxTemplateBytes());
        return change(owner, ra, () -> formats.createWord(owner, name, settings.toSettings(false),
                file.getOriginalFilename(), content), "قالب ورد بررسی و ثبت شد.");
    }

    @PostMapping("/print-formats/{id}/versions")
    public String addVersion(@PathVariable Long id, SettingsForm settings,
                             @RequestParam(value = "file", required = false) MultipartFile file,
                             RedirectAttributes ra) throws IOException {
        PrintOwner owner = formats.require(id).owner();
        byte[] content = read(file, formats.maxTemplateBytes());
        return change(owner, ra, () -> formats.addVersion(id, settings.toSettings(settings.correction()),
                file == null ? null : file.getOriginalFilename(), content), "نسخهٔ تازهٔ فرمت چاپ ثبت شد.");
    }

    @PostMapping("/print-formats/{id}/details")
    public String rename(@PathVariable Long id, @RequestParam String name,
                         @RequestParam(defaultValue = "0") int sortOrder, RedirectAttributes ra) {
        PrintOwner owner = formats.require(id).owner();
        return change(owner, ra, () -> {
            formats.rename(id, name, sortOrder);
            return List.of();
        }, "نام فرمت چاپ ذخیره شد.");
    }

    @PostMapping("/print-formats/{id}/active")
    public String setActive(@PathVariable Long id, @RequestParam boolean active, RedirectAttributes ra) {
        PrintOwner owner = formats.require(id).owner();
        return change(owner, ra, () -> {
            formats.setActive(id, active);
            return List.of();
        }, active ? "فرمت چاپ فعال شد." : "فرمت چاپ کنار گذاشته شد و دیگر در صفحه‌ها نیست.");
    }

    /** A Word file with every marker in its place, to be styled and uploaded back. */
    @GetMapping("/print-formats/starter")
    public ResponseEntity<byte[]> starter(@RequestParam String ownerType, @RequestParam(required = false) Long ownerId) {
        PrintOwner owner = owner(ownerType, ownerId);
        String name = owners.requireManageable(owner);
        return PrintWebController.download("قالب آماده - " + name + ".docx",
                StarterTemplate.build(owners.catalog(owner), owners.classesOf(owner)));
    }

    @GetMapping("/print-formats/{id}/versions/{versionId}/file")
    public ResponseEntity<byte[]> file(@PathVariable Long id, @PathVariable Long versionId) {
        PrintFormat format = requireWord(id);
        PrintFormatVersion version = formats.requireVersion(format, versionId);
        return PrintWebController.download(version.getFileName(), formats.templateOf(version));
    }

    /** The newest version tried on one record: the person must be able to open that record too. */
    @GetMapping("/print-formats/{id}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable Long id, @RequestParam Long recordId) {
        PrintFormat format = requireWord(id);
        return PrintWebController.download(print.preview(format, formats.versionFor(format, null), recordId));
    }

    @PostMapping("/print-formats/letterhead")
    @PreAuthorize("hasAuthority('POST:/settings')")
    public String letterhead(@RequestParam(required = false) String organisationName,
                             @RequestParam(value = "logo", required = false) MultipartFile logo,
                             @RequestParam(defaultValue = "false") boolean removeLogo, RedirectAttributes ra) throws IOException {
        byte[] content = read(logo, LetterheadService.MAX_LOGO_BYTES);
        return change(PrintOwner.CUSTOM_SHEETS, ra, () -> {
            letterhead.save(organisationName, content, removeLogo);
            return List.of();
        }, "سربرگ چاپ ذخیره شد.");
    }

    // ------------------------------------------------------------------

    /** The version settings of the page's forms. An unticked box posts nothing. */
    public record SettingsForm(String documentCode, String documentRevision, Boolean landscape, Boolean includePhotos,
                               String inForce) {
        boolean correction() {
            return "correction".equals(inForce);
        }

        PrintFormatService.Settings toSettings(boolean correction) {
            return new PrintFormatService.Settings(documentCode, documentRevision, Boolean.TRUE.equals(landscape),
                    Boolean.TRUE.equals(includePhotos), correction);
        }
    }

    /**
     * The upload, but never more than one byte past its limit: enough for the service to refuse it by
     * size, and not the 25 MB a request may carry (issue R-52).
     */
    static byte[] read(MultipartFile file, int limit) throws IOException {
        if (file == null) {
            return null;
        }
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(limit + 1);
        }
    }

    private String change(PrintOwner owner, RedirectAttributes ra, Supplier<List<String>> action, String done) {
        try {
            List<String> warnings = action.get();
            ra.addFlashAttribute("successMessage", done);
            if (!warnings.isEmpty()) {
                ra.addFlashAttribute("printWarnings", warnings);
            }
        } catch (com.hnp.backendofflinefirst.printing.word.RejectedTemplateException e) {
            // Several mistakes at once read better as a list on the page than in one passing message.
            ra.addFlashAttribute("printProblems", e.problems());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", com.hnp.backendofflinefirst.ui.ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:" + url(owner);
    }

    private PrintFormat requireWord(Long id) {
        PrintFormat format = formats.require(id);
        owners.requireManageable(format.owner());
        if (format.getKind() != PrintFormatKind.WORD) {
            throw new IllegalArgumentException("Print format not found.");
        }
        return format;
    }

    private static PrintOwner owner(String type, Long id) {
        try {
            return new PrintOwner(PrintOwnerType.valueOf(type.trim().toUpperCase(Locale.ROOT)), id);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Print format owner is invalid.");
        }
    }

    private static String url(PrintOwner owner) {
        return "/print-formats?ownerType=" + owner.type() + (owner.id() == null ? "" : "&ownerId=" + owner.id());
    }

    private static String backUrl(PrintOwner owner) {
        return switch (owner.type()) {
            case FORM -> "/forms";
            case TEMPLATE -> "/log-sheet-templates";
            case CUSTOM_SHEET -> "/settings";
        };
    }
}
