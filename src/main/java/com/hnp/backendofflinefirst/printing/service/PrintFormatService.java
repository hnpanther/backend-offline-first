package com.hnp.backendofflinefirst.printing.service;

import com.hnp.backendofflinefirst.printing.PrintProperties;
import com.hnp.backendofflinefirst.printing.domain.PrintFormatKind;
import com.hnp.backendofflinefirst.printing.domain.PrintOwner;
import com.hnp.backendofflinefirst.printing.entity.PrintFormat;
import com.hnp.backendofflinefirst.printing.entity.PrintFormatVersion;
import com.hnp.backendofflinefirst.printing.repository.PrintFileStore;
import com.hnp.backendofflinefirst.printing.repository.PrintFormatRepository;
import com.hnp.backendofflinefirst.printing.repository.PrintFormatVersionRepository;
import com.hnp.backendofflinefirst.printing.word.RejectedTemplateException;
import com.hnp.backendofflinefirst.printing.word.WordTemplateInspector;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The print formats of an owner and their versions. A version is never changed: a new setting or a new
 * file is a new version, in force for records finished from now on; correcting a mistake instead puts
 * the new version in the place of the one it corrects.
 */
@Service
@RequiredArgsConstructor
public class PrintFormatService {

    private final PrintProperties properties;
    private final PrintFormatRepository formats;
    private final PrintFormatVersionRepository versions;
    private final PrintFileStore files;
    private final PrintOwnerService owners;
    private final WordTemplateInspector inspector;

    /** What a print button or its menu offers. */
    public record Option(Long id, String name, boolean word) {
    }

    /** @param correction in force from the same moment as the current version, not from now */
    public record Settings(String documentCode, String documentRevision, boolean landscape, boolean includePhotos,
                           boolean correction) {
    }

    /** One format on the management page; {@code versions} newest first, never empty. */
    public record Managed(PrintFormat format, List<PrintFormatVersion> versions) {
        public PrintFormatVersion current() {
            return versions.getFirst();
        }

        public boolean word() {
            return format.getKind() == PrintFormatKind.WORD;
        }
    }

    // ------------------------------------------------------------------ reading

    /** The active formats of an owner; none when printing is switched off or nobody defined one. */
    @Transactional(readOnly = true)
    public List<Option> options(PrintOwner owner) {
        if (!properties.isEnabled()) {
            return List.of();
        }
        return ofOwner(owner).stream().filter(format -> Boolean.TRUE.equals(format.getActive()))
                .map(format -> new Option(format.getId(), format.getName(), format.getKind() == PrintFormatKind.WORD)).toList();
    }

    @Transactional(readOnly = true)
    public List<Managed> manage(PrintOwner owner) {
        List<PrintFormat> found = ofOwner(owner);
        Map<Long, List<PrintFormatVersion>> byFormat = versions.findByPrintFormatIdInOrderByVersionNoDesc(
                        found.stream().map(PrintFormat::getId).toList()).stream()
                .collect(Collectors.groupingBy(PrintFormatVersion::getPrintFormatId));
        return found.stream().filter(format -> byFormat.containsKey(format.getId()))
                .map(format -> new Managed(format, byFormat.get(format.getId()))).toList();
    }

    /** An active format of exactly this owner; anything else is «not found», whatever its id. */
    @Transactional(readOnly = true)
    public PrintFormat requireActive(PrintOwner owner, Long formatId, PrintFormatKind kind) {
        return formats.findById(formatId)
                .filter(format -> Boolean.TRUE.equals(format.getActive()) && format.getKind() == kind && format.owner().equals(owner))
                .orElseThrow(() -> new IllegalArgumentException("Print format not found."));
    }

    @Transactional(readOnly = true)
    public PrintFormat require(Long formatId) {
        return formats.findById(formatId).orElseThrow(() -> new IllegalArgumentException("Print format not found."));
    }

    /**
     * The version a record prints with: the one in force when it was finished. A record that is not
     * finished prints with today's, and one finished before the format existed with the first.
     */
    @Transactional(readOnly = true)
    public PrintFormatVersion versionFor(PrintFormat format, Long finishedAt) {
        return inForce(versions.findByPrintFormatIdOrderByVersionNoDesc(format.getId()), finishedAt);
    }

    static PrintFormatVersion inForce(List<PrintFormatVersion> all, Long finishedAt) {
        Comparator<PrintFormatVersion> latest = Comparator.comparing(PrintFormatVersion::getEffectiveFrom)
                .thenComparing(PrintFormatVersion::getVersionNo);
        Comparator<PrintFormatVersion> earliest = Comparator.comparing(PrintFormatVersion::getEffectiveFrom)
                .thenComparing(PrintFormatVersion::getVersionNo, Comparator.reverseOrder());
        return all.stream().filter(version -> finishedAt == null || version.getEffectiveFrom() <= finishedAt).max(latest)
                .or(() -> all.stream().min(earliest))
                .orElseThrow(() -> new IllegalStateException("A print format has no version."));
    }

    @Transactional(readOnly = true)
    public PrintFormatVersion requireVersion(PrintFormat format, Long versionId) {
        return versions.findById(versionId).filter(version -> version.getPrintFormatId().equals(format.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Print format not found."));
    }

    @Transactional(readOnly = true)
    public byte[] templateOf(PrintFormatVersion version) {
        return files.template(version.getId()).orElseThrow(() -> new IllegalStateException("The Word template of this format is missing."));
    }

    // ------------------------------------------------------------------ changing

    @Transactional
    public PrintFormat createStandard(PrintOwner owner, String name, Settings settings) {
        owners.requireManageable(owner);
        PrintFormat format = create(owner, PrintFormatKind.STANDARD, name);
        addVersion(format, settings, null, null, null);
        return format;
    }

    /** @return what the file's check found worth saying; refused as a whole when it found a mistake */
    @Transactional
    public List<String> createWord(PrintOwner owner, String name, Settings settings, String fileName, byte[] content) {
        owners.requireManageable(owner);
        var inspected = inspect(owner, fileName, content);
        addVersion(create(owner, PrintFormatKind.WORD, name), settings, fileName, inspected, null);
        return inspected.warnings();
    }

    @Transactional
    public List<String> addVersion(Long formatId, Settings settings, String fileName, byte[] content) {
        PrintFormat format = formats.findForUpdate(formatId)
                .orElseThrow(() -> new IllegalArgumentException("Print format not found."));
        owners.requireManageable(format.owner());
        PrintFormatVersion current = versions.findByPrintFormatIdOrderByVersionNoDesc(formatId).getFirst();
        boolean word = format.getKind() == PrintFormatKind.WORD;
        // New settings without a new file keep the file of the current version.
        byte[] file = word && (content == null || content.length == 0) ? templateOf(current) : content;
        var inspected = word ? inspect(format.owner(), fileName == null || fileName.isBlank() ? current.getFileName() : fileName, file) : null;
        addVersion(format, settings, fileName == null || fileName.isBlank() ? current.getFileName() : fileName, inspected, current);
        return inspected == null ? List.of() : inspected.warnings();
    }

    @Transactional
    public void rename(Long formatId, String name, int sortOrder) {
        PrintFormat format = formats.findForUpdate(formatId)
                .orElseThrow(() -> new IllegalArgumentException("Print format not found."));
        owners.requireManageable(format.owner());
        String clean = requireName(format.owner(), formatId, name);
        format.setName(clean);
        format.setSortOrder(Math.clamp(sortOrder, 0, 9_999));
        format.setUpdatedAt(System.currentTimeMillis());
        formats.save(format);
    }

    @Transactional
    public void setActive(Long formatId, boolean active) {
        PrintFormat format = formats.findForUpdate(formatId)
                .orElseThrow(() -> new IllegalArgumentException("Print format not found."));
        owners.requireManageable(format.owner());
        format.setActive(active);
        format.setUpdatedAt(System.currentTimeMillis());
        formats.save(format);
    }

    private PrintFormat create(PrintOwner owner, PrintFormatKind kind, String name) {
        String clean = requireName(owner, null, name);
        if (kind == PrintFormatKind.STANDARD && ofOwner(owner).stream().anyMatch(f -> f.getKind() == PrintFormatKind.STANDARD)) {
            throw new IllegalArgumentException("This owner already has a standard print format.");
        }
        long now = System.currentTimeMillis();
        PrintFormat format = new PrintFormat();
        format.setOwner(owner);
        format.setKind(kind);
        format.setName(clean);
        format.setCreatedByUserId(SecurityUtils.currentUserId());
        format.setCreatedAt(now);
        format.setUpdatedAt(now);
        return formats.saveAndFlush(format);
    }

    private void addVersion(PrintFormat format, Settings settings, String fileName,
                            WordTemplateInspector.Inspected file, PrintFormatVersion current) {
        long now = System.currentTimeMillis();
        PrintFormatVersion version = new PrintFormatVersion();
        version.setPrintFormatId(format.getId());
        version.setVersionNo(current == null ? 1 : current.getVersionNo() + 1);
        version.setEffectiveFrom(settings.correction() && current != null ? current.getEffectiveFrom() : now);
        version.setDocumentCode(clean(settings.documentCode(), 60, "کد سند"));
        version.setDocumentRevision(clean(settings.documentRevision(), 30, "بازنگری"));
        version.setLandscape(settings.landscape());
        version.setIncludePhotos(settings.includePhotos());
        version.setCreatedByUserId(SecurityUtils.currentUserId());
        version.setCreatedAt(now);
        if (file != null) {
            version.setFileName(safeName(fileName));
            version.setSizeBytes((long) file.content().length);
            version.setSha256(sha256(file.content()));
            version.setMarkers(file.markers());
            version.setFonts(file.fonts());
        }
        Long id = versions.saveAndFlush(version).getId();
        if (file != null) {
            files.saveTemplate(id, file.content());
        }
    }

    public int maxTemplateBytes() {
        return properties.getMaxTemplateBytes();
    }

    private WordTemplateInspector.Inspected inspect(PrintOwner owner, String fileName, byte[] content) {
        if (content == null || content.length == 0) {
            throw new RejectedTemplateException("فایلی انتخاب نشده است.");
        }
        if (content.length > properties.getMaxTemplateBytes()) {
            throw new RejectedTemplateException("حجم فایل ورد از حد مجاز (" + Math.max(1, properties.getMaxTemplateBytes() / (1024 * 1024)) + " مگابایت) بیشتر است.");
        }
        if (fileName == null || !fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".docx")) {
            throw new RejectedTemplateException("فقط فایل ورد با قالب docx پذیرفته می‌شود. در Word از «Save As» نوع Word Document را انتخاب کنید.");
        }
        return inspector.inspect(content, owners.catalog(owner));
    }

    private String requireName(PrintOwner owner, Long except, String name) {
        String clean = clean(name, 120, "نام فرمت");
        if (clean == null) {
            throw new IllegalArgumentException("نام فرمت چاپ را بنویسید.");
        }
        boolean taken = ofOwner(owner).stream()
                .anyMatch(format -> !format.getId().equals(except) && format.getName().equalsIgnoreCase(clean));
        if (taken) {
            throw new IllegalArgumentException("فرمت دیگری با نام «" + clean + "» برای همین مورد وجود دارد.");
        }
        return clean;
    }

    private List<PrintFormat> ofOwner(PrintOwner owner) {
        return formats.findForOwner(owner.type(), owner.id() == null ? 0L : owner.id());
    }

    private static String clean(String value, int most, String what) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        if (text.length() > most) {
            throw new IllegalArgumentException(what + " نباید بیشتر از " + most + " نویسه باشد.");
        }
        return text;
    }

    private static String safeName(String name) {
        String last = name == null ? "template.docx" : name.replace('\\', '/');
        last = last.substring(last.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").trim();
        return last.length() > 200 ? last.substring(last.length() - 200) : last;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
