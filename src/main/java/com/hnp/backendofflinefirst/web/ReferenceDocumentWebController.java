package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.ListExportSupport;
import jakarta.servlet.http.HttpServletResponse;
import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import com.hnp.backendofflinefirst.service.ReferenceDocumentService;
import com.hnp.backendofflinefirst.storage.ReferenceDocumentStorage;
import com.hnp.backendofflinefirst.web.support.ReferenceDocumentResponses;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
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
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.InputStream;

/**
 * Reference documents in the panel (V60, roadmap §61 A): one management page per owner — a
 * template, a form, an asset or a class — and the routes the bundled viewer reads the bytes
 * from.
 *
 * <p>Reading reuses the owner's own authority and scope (docs/security.md §4); changing needs
 * {@code POST:/reference-documents} and the right to edit the owner, checked in the service.
 */
@Controller
@RequiredArgsConstructor
public class ReferenceDocumentWebController {

    /** Whoever may open any one of the four owners' pages may open this one — for that owner. */
    static final String ANY_OWNER_READ = "hasAnyAuthority('GET:/log-sheet-templates','GET:/forms',"
            + "'GET:/asset-entries','GET:/asset-classes')";

    private final ReferenceDocumentService documents;
    private final ListExportSupport exportSupport;

    @GetMapping("/reference-documents")
    @PreAuthorize(ANY_OWNER_READ)
    public String page(@RequestParam String ownerType, @RequestParam Long ownerId, Model model) {
        ReferenceDocumentService.Owner owner = owner(ownerType, ownerId);
        ReferenceDocumentService.OwnerPage page = documents.ownerPage(owner);
        model.addAttribute("activePage", activePage(owner.type()));
        model.addAttribute("ownerPage", page);
        model.addAttribute("ownerTypeLabel", owner.type().labelFa());
        model.addAttribute("backUrl", backUrl(owner));
        model.addAttribute("maxFileSizeMb", Math.max(1, documents.maxFileSizeBytes() / (1024 * 1024)));
        return "reference-documents";
    }

    /**
     * «خروجی اکسل» of one owner's documents (roadmap §67): the rows of the page — never the files —
     * under the owner's own read rule, exactly as the page.
     */
    @GetMapping("/reference-documents/export")
    @PreAuthorize(ANY_OWNER_READ)
    public void export(@RequestParam String ownerType, @RequestParam Long ownerId,
                       HttpServletResponse response) throws IOException {
        ReferenceDocumentService.Owner owner = owner(ownerType, ownerId);
        ReferenceDocumentService.OwnerPage page = documents.ownerPage(owner);
        exportSupport.write(response, "reference-documents-export.xlsx", "documents", new String[]{
                "شناسه", "مالک", "عنوان", "توضیح", "فایل", "حجم (بایت)", "نسخه", "انتشار"
        }, ListExportSupport.rows(exportSupport.capped(page.documents()), d -> new Object[]{
                d.id(), owner.type().labelFa() + ": " + page.ownerName(), d.title(), d.description(), d.fileName(),
                d.sizeBytes(), d.revision(), exportSupport.date(d.uploadedAt())
        }));
    }

    /** The bytes, for the management page's viewer. */
    @GetMapping("/reference-documents/{documentId}/content")
    @PreAuthorize(ANY_OWNER_READ)
    public ResponseEntity<Resource> content(@PathVariable Long documentId,
                                            @RequestParam String ownerType, @RequestParam Long ownerId) {
        return ReferenceDocumentResponses.stream(() -> documents.openForOwner(owner(ownerType, ownerId), documentId));
    }

    /** A document of a round, from its fill page: the round's own read rule. */
    @GetMapping("/log-sheets/{id}/documents/{documentId}")
    @PreAuthorize("hasAnyAuthority('GET:/log-sheets/{id}','GET:/log-sheets/{id}/fill')")
    public ResponseEntity<Resource> forRound(@PathVariable Long id, @PathVariable Long documentId) {
        return ReferenceDocumentResponses.stream(() -> documents.openForRound(id, documentId));
    }

    /** A document of a form, from its filing page or the form's own pages. */
    @GetMapping("/forms/{id}/documents/{documentId}")
    @PreAuthorize("hasAnyAuthority('GET:/forms','POST:/form-submissions/draft')")
    public ResponseEntity<Resource> forForm(@PathVariable Long id, @PathVariable Long documentId) {
        return ReferenceDocumentResponses.stream(() -> documents.openForForm(id, documentId));
    }

    /** A form's document from a filing's detail page: the filing's own read rule. */
    @GetMapping("/form-submissions/{id}/documents/{documentId}")
    @PreAuthorize("hasAuthority('GET:/form-submissions/{id}')")
    public ResponseEntity<Resource> forSubmission(@PathVariable Long id, @PathVariable Long documentId) {
        return ReferenceDocumentResponses.stream(() -> documents.openForSubmission(id, documentId));
    }

    @PostMapping("/reference-documents")
    @PreAuthorize("hasAuthority('POST:/reference-documents')")
    public String upload(@RequestParam String ownerType, @RequestParam Long ownerId,
                         @RequestParam(required = false) String title,
                         @RequestParam(required = false) String description,
                         @RequestParam("file") MultipartFile file,
                         RedirectAttributes ra) throws IOException {
        ReferenceDocumentService.Owner owner = owner(ownerType, ownerId);
        try (InputStream in = file.isEmpty() ? null : file.getInputStream()) {
            documents.upload(owner, title, description, in, file.getOriginalFilename());
            ra.addFlashAttribute("successMessage", "سند منتشر شد.");
        } catch (IllegalArgumentException e) {
            // Refused content (RejectedDocumentException is one) or an over-long title: the
            // service's message is the operator's, in Persian.
            ra.addFlashAttribute("errorMessage", e.getMessage());
        }
        return redirect(owner);
    }

    @PostMapping("/reference-documents/{documentId}/replace")
    @PreAuthorize("hasAuthority('POST:/reference-documents')")
    public String replace(@PathVariable Long documentId,
                          @RequestParam String ownerType, @RequestParam Long ownerId,
                          @RequestParam(required = false) String title,
                          @RequestParam(required = false) String description,
                          @RequestParam("file") MultipartFile file,
                          RedirectAttributes ra) throws IOException {
        ReferenceDocumentService.Owner owner = owner(ownerType, ownerId);
        try (InputStream in = file.isEmpty() ? null : file.getInputStream()) {
            documents.replace(owner, documentId, title, description, in, file.getOriginalFilename());
            ra.addFlashAttribute("successMessage", "نسخه تازه سند منتشر شد.");
        } catch (IllegalArgumentException e) {
            // Refused content (RejectedDocumentException is one) or an over-long title: the
            // service's message is the operator's, in Persian.
            ra.addFlashAttribute("errorMessage", e.getMessage());
        } catch (ReferenceDocumentService.DocumentNotFoundException e) {
            ra.addFlashAttribute("errorMessage", "این سند دیگر روی این مورد منتشر نیست.");
        }
        return redirect(owner);
    }

    @PostMapping("/reference-documents/{documentId}/details")
    @PreAuthorize("hasAuthority('POST:/reference-documents')")
    public String details(@PathVariable Long documentId,
                          @RequestParam String ownerType, @RequestParam Long ownerId,
                          @RequestParam(required = false) String title,
                          @RequestParam(required = false) String description,
                          @RequestParam(required = false) Integer sortOrder,
                          RedirectAttributes ra) {
        ReferenceDocumentService.Owner owner = owner(ownerType, ownerId);
        try {
            documents.updateDetails(owner, documentId, title, description, sortOrder);
            ra.addFlashAttribute("successMessage", "مشخصات سند ذخیره شد.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", e.getMessage());
        } catch (ReferenceDocumentService.DocumentNotFoundException e) {
            ra.addFlashAttribute("errorMessage", "این سند دیگر روی این مورد منتشر نیست.");
        }
        return redirect(owner);
    }

    @PostMapping("/reference-documents/{documentId}/withdraw")
    @PreAuthorize("hasAuthority('POST:/reference-documents')")
    public String withdraw(@PathVariable Long documentId,
                           @RequestParam String ownerType, @RequestParam Long ownerId,
                           RedirectAttributes ra) {
        ReferenceDocumentService.Owner owner = owner(ownerType, ownerId);
        try {
            documents.withdraw(owner, documentId);
            ra.addFlashAttribute("successMessage", "سند از این مورد برداشته شد.");
        } catch (ReferenceDocumentService.DocumentNotFoundException e) {
            ra.addFlashAttribute("errorMessage", "این سند دیگر روی این مورد منتشر نیست.");
        }
        return redirect(owner);
    }

    private static ReferenceDocumentService.Owner owner(String ownerType, Long ownerId) {
        return new ReferenceDocumentService.Owner(ReferenceDocumentOwnerType.parse(ownerType), ownerId);
    }

    private static String redirect(ReferenceDocumentService.Owner owner) {
        return "redirect:" + UriComponentsBuilder.fromPath("/reference-documents")
                .queryParam("ownerType", owner.type().name())
                .queryParam("ownerId", owner.id())
                .build().toUriString();
    }

    /** Where «بازگشت» leads: the owner's own list or page. */
    static String backUrl(ReferenceDocumentService.Owner owner) {
        return switch (owner.type()) {
            case TEMPLATE -> "/log-sheet-templates";
            case FORM -> "/forms";
            case ASSET -> "/asset-entries/" + owner.id() + "/parameters";
            case ASSET_CLASS -> "/asset-classes";
        };
    }

    private static String activePage(ReferenceDocumentOwnerType type) {
        return switch (type) {
            case TEMPLATE -> "log-sheet-templates";
            case FORM -> "forms";
            case ASSET -> "asset-entries";
            case ASSET_CLASS -> "asset-classes";
        };
    }
}
