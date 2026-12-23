package com.hnp.backendofflinefirst.printing.service;

import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.printing.PrintProperties;
import com.hnp.backendofflinefirst.printing.document.PrintDocument;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Picture;
import com.hnp.backendofflinefirst.printing.document.PrintDocumentAssembler;
import com.hnp.backendofflinefirst.printing.domain.PrintFormatKind;
import com.hnp.backendofflinefirst.printing.domain.PrintOwner;
import com.hnp.backendofflinefirst.printing.domain.PrintOwnerType;
import com.hnp.backendofflinefirst.printing.entity.PrintFormat;
import com.hnp.backendofflinefirst.printing.entity.PrintFormatVersion;
import com.hnp.backendofflinefirst.printing.repository.PrintFileStore;
import com.hnp.backendofflinefirst.printing.word.WordFiller;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AttachmentService;
import com.hnp.backendofflinefirst.service.FormAccessService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.LogSheetAccessService;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Semaphore;

/**
 * Prints one record with one format. Each entry point first opens the record through the access service
 * its own page uses, so nobody can print what they cannot open; the format is then looked up under that
 * record's owner, so a format id from another form finds nothing.
 */
@Slf4j
@Service
public class PrintService {

    private final PrintProperties properties;
    private final PrintFormatService formats;
    private final PrintDocumentAssembler assembler;
    private final WordFiller filler;
    private final PrintFileStore files;
    private final AttachmentService attachments;
    private final FormAccessService filingAccess;
    private final FormDefinitionService forms;
    private final LogSheetAccessService roundAccess;
    private final ReferenceLabelService labels;
    private final DateUtils dates;
    private final Semaphore building;

    public PrintService(PrintProperties properties, PrintFormatService formats, PrintDocumentAssembler assembler,
                        WordFiller filler, PrintFileStore files, AttachmentService attachments,
                        FormAccessService filingAccess, FormDefinitionService forms, LogSheetAccessService roundAccess,
                        ReferenceLabelService labels, DateUtils dates) {
        this.properties = properties;
        this.formats = formats;
        this.assembler = assembler;
        this.filler = filler;
        this.files = files;
        this.attachments = attachments;
        this.filingAccess = filingAccess;
        this.forms = forms;
        this.roundAccess = roundAccess;
        this.labels = labels;
        this.dates = dates;
        this.building = new Semaphore(Math.max(1, properties.getConcurrentDocuments()));
    }

    /** What the standard page shows. */
    public record Page(PrintDocument document, PrintFormat format, PrintFormatVersion version, String organisation,
                       boolean logo, String printedAt, String printedBy) {
    }

    public record WordFile(String fileName, byte[] content) {
    }

    // ------------------------------------------------------------------ the standard page

    public Page filingPage(Long filingId, Long formatId) {
        FormSubmission filing = visibleFiling(filingId);
        return page(formats.requireActive(ownerOf(filing), formatId, PrintFormatKind.STANDARD), filingDocument(filing), finishedAt(filing));
    }

    public Page roundPage(Long sheetId, Long formatId) {
        LogSheet sheet = roundAccess.requireVisibleLogSheet(sheetId);
        return page(formats.requireActive(ownerOf(sheet), formatId, PrintFormatKind.STANDARD), assembler.round(sheet), finishedAt(sheet));
    }

    private Page page(PrintFormat format, PrintDocument document, Long finishedAt) {
        var letterhead = files.letterhead();
        return new Page(document, format, formats.versionFor(format, finishedAt),
                Objects.toString(letterhead.organisationName(), ""), letterhead.hasLogo(),
                dates.format(System.currentTimeMillis()), me());
    }

    // ------------------------------------------------------------------ Word

    public WordFile filingWord(Long filingId, Long formatId) {
        FormSubmission filing = visibleFiling(filingId);
        PrintFormat format = formats.requireActive(ownerOf(filing), formatId, PrintFormatKind.WORD);
        return word(format, formats.versionFor(format, finishedAt(filing)), filingDocument(filing));
    }

    public WordFile roundWord(Long sheetId, Long formatId) {
        LogSheet sheet = roundAccess.requireVisibleLogSheet(sheetId);
        PrintFormat format = formats.requireActive(ownerOf(sheet), formatId, PrintFormatKind.WORD);
        return word(format, formats.versionFor(format, finishedAt(sheet)), assembler.round(sheet));
    }

    /** A version of a format tried on one record the administrator may open: the check before it is used. */
    public WordFile preview(PrintFormat format, PrintFormatVersion version, Long recordId) {
        PrintDocument document;
        if (format.getOwnerType() == PrintOwnerType.FORM) {
            FormSubmission filing = visibleFiling(recordId);
            requireSame(format.owner(), ownerOf(filing));
            document = filingDocument(filing);
        } else {
            LogSheet sheet = roundAccess.requireVisibleLogSheet(recordId);
            requireSame(format.owner(), ownerOf(sheet));
            document = assembler.round(sheet);
        }
        return word(format, version, document);
    }

    private WordFile word(PrintFormat format, PrintFormatVersion version, PrintDocument document) {
        byte[] template = formats.templateOf(version);
        if (!building.tryAcquire()) {
            throw new IllegalStateException("Another print file is being built.");
        }
        try {
            var letterhead = files.letterhead();
            Map<String, String> extra = new LinkedHashMap<>();
            extra.put("org.name", letterhead.organisationName());
            extra.put("print.at", dates.format(System.currentTimeMillis()));
            extra.put("print.by", me());
            extra.put("document.code", version.getDocumentCode());
            extra.put("document.revision", version.getDocumentRevision());
            byte[] content = filler.fill(template, new WordFiller.Job(document, extra,
                    letterhead.hasLogo() ? letterhead.logo() : null, picture -> load(document, picture),
                    properties.getMaxPhotos()));
            return new WordFile(format.getName() + "-" + document.id() + ".docx", content);
        } finally {
            building.release();
        }
    }

    /**
     * The bytes of a picture the document names. The assembler only calls a file present when it belongs
     * to this very record; the owner is compared again here because an id in a stored answer is a
     * device's text.
     */
    private byte[] load(PrintDocument document, Picture picture) {
        try {
            var file = attachments.download(picture.attachmentId());
            Long owner = document.round() ? file.attachment().getLogSheetId() : file.attachment().getFormSubmissionId();
            if (!Objects.equals(owner, document.id())) {
                return null;
            }
            try (InputStream in = file.content().getInputStream()) {
                return in.readAllBytes();
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Picture {} could not be placed in the print of record {}: {}", picture.attachmentId(), document.id(), e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------ the record

    private FormSubmission visibleFiling(Long id) {
        return filingAccess.requireVisible(SecurityUtils.currentUserId(), id);
    }

    private PrintDocument filingDocument(FormSubmission filing) {
        return assembler.filing(filing, forms.require(filing.getFormDefinitionId()));
    }

    public static PrintOwner ownerOf(FormSubmission filing) {
        return PrintOwner.form(filing.getFormDefinitionId());
    }

    public static PrintOwner ownerOf(LogSheet sheet) {
        return PrintOwner.round(sheet.getTemplateId());
    }

    private static Long finishedAt(FormSubmission filing) {
        return filing.getSubmittedAt();
    }

    private static Long finishedAt(LogSheet sheet) {
        return sheet.getCompletedAt();
    }

    private static void requireSame(PrintOwner expected, PrintOwner actual) {
        if (!expected.equals(actual)) {
            throw new IllegalArgumentException("This record does not belong to the format's owner.");
        }
    }

    private String me() {
        Long id = SecurityUtils.currentUserId();
        return id == null ? "" : labels.userDisplayName(id);
    }
}
