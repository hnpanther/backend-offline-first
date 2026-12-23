package com.hnp.backendofflinefirst.web.printing;

import com.hnp.backendofflinefirst.printing.document.AssetTables;
import com.hnp.backendofflinefirst.printing.repository.PrintFileStore;
import com.hnp.backendofflinefirst.printing.service.PrintService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.nio.charset.StandardCharsets;

/**
 * Printing one record. Each route is under the record's own address and asks for the authority that
 * opens it; there is no «may print» right, because a printed page shows nothing the page does not.
 */
@Controller
@RequiredArgsConstructor
@ConditionalOnProperty("app.print.enabled")
public class PrintWebController {

    static final MediaType DOCX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    private final PrintService print;
    private final PrintFileStore files;

    @GetMapping("/form-submissions/{id}/print/{formatId}")
    @PreAuthorize("hasAuthority('GET:/form-submissions/{id}')")
    public String filing(@PathVariable Long id, @PathVariable Long formatId, Model model) {
        return page(print.filingPage(id, formatId), "/form-submissions/" + id, model);
    }

    @GetMapping("/form-submissions/{id}/print/{formatId}/word")
    @PreAuthorize("hasAuthority('GET:/form-submissions/{id}')")
    public ResponseEntity<byte[]> filingWord(@PathVariable Long id, @PathVariable Long formatId) {
        return download(print.filingWord(id, formatId));
    }

    @GetMapping("/log-sheets/{id}/print/{formatId}")
    @PreAuthorize("hasAuthority('GET:/log-sheets/{id}')")
    public String round(@PathVariable Long id, @PathVariable Long formatId, Model model) {
        return page(print.roundPage(id, formatId), "/log-sheets/" + id, model);
    }

    @GetMapping("/log-sheets/{id}/print/{formatId}/word")
    @PreAuthorize("hasAuthority('GET:/log-sheets/{id}')")
    public ResponseEntity<byte[]> roundWord(@PathVariable Long id, @PathVariable Long formatId) {
        return download(print.roundWord(id, formatId));
    }

    /** The organisation's logo: it stands on every printed page, so whoever may open one may load it. */
    @GetMapping("/print-formats/logo")
    @PreAuthorize("hasAnyAuthority('GET:/form-submissions/{id}','GET:/log-sheets/{id}','POST:/settings')")
    public ResponseEntity<byte[]> logo() {
        var letterhead = files.letterhead();
        return letterhead.hasLogo()
                ? ResponseEntity.ok().contentType(MediaType.parseMediaType(letterhead.logoType()))
                        .header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noCache().cachePrivate())
                        .body(letterhead.logo())
                : ResponseEntity.notFound().build();
    }

    private static String page(PrintService.Page page, String recordUrl, Model model) {
        boolean landscape = page.version().isLandscape();
        model.addAttribute("page", page);
        model.addAttribute("doc", page.document());
        model.addAttribute("recordUrl", recordUrl);
        model.addAttribute("sections", AssetTables.sections(page.document(), landscape));
        model.addAttribute("signatures", AssetTables.signatures(page.document()));
        model.addAttribute("photos", page.version().isIncludePhotos() ? AssetTables.photos(page.document()) : java.util.List.of());
        return "print/record";
    }

    static ResponseEntity<byte[]> download(PrintService.WordFile file) {
        return download(file.fileName(), file.content());
    }

    static ResponseEntity<byte[]> download(String fileName, byte[] content) {
        return ResponseEntity.ok().contentType(DOCX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(fileName, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(content);
    }
}
