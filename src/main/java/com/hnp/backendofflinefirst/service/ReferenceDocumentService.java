package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import com.hnp.backendofflinefirst.dto.ReferenceDocumentDto;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.ReferenceDocument;
import com.hnp.backendofflinefirst.entity.ReferenceDocumentLink;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.ReferenceDocumentLinkRepository;
import com.hnp.backendofflinefirst.repository.ReferenceDocumentRepository;
import com.hnp.backendofflinefirst.security.PermissionCodes;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.storage.ReferenceDocumentStorage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Reference documents (V60, roadmap §61 A): PDF files a template, a form, an asset or an asset
 * class links to.
 *
 * <p><b>Who may read a document is who may read its owner.</b> No method here opens a document
 * by its id alone: each read names the owner it comes through — a round, a form, or (on the
 * panel's management page) the owner itself — checks the caller against that owner exactly as
 * the owner's own pages do, and then refuses any document not linked to it. A document
 * therefore can never be wider than the thing it explains, and a guessed id reaches nothing.
 *
 * <p><b>Managing</b> a document needs {@code POST:/reference-documents} <em>and</em> the right
 * to edit its owner, so a role that may not change a form cannot change what the form shows.
 */
@Slf4j
@Service
public class ReferenceDocumentService {

    static final int MAX_TITLE = 255;
    static final int MAX_DESCRIPTION = 1000;
    static final int MAX_FILE_NAME = 255;

    private final ReferenceDocumentRepository documentRepository;
    private final ReferenceDocumentLinkRepository linkRepository;
    private final ReferenceDocumentStorage storage;
    private final LogSheetTemplateService templateService;
    private final FormDefinitionService formDefinitionService;
    private final FormAccessService formAccessService;
    private final AssetAccessService assetAccessService;
    private final AssetClassRepository assetClassRepository;
    private final LogSheetAccessService logSheetAccessService;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final PlatformTransactionManager transactionManager;
    private final long maxFileSizeBytes;

    public ReferenceDocumentService(ReferenceDocumentRepository documentRepository,
                                    ReferenceDocumentLinkRepository linkRepository,
                                    ReferenceDocumentStorage storage,
                                    LogSheetTemplateService templateService,
                                    FormDefinitionService formDefinitionService,
                                    FormAccessService formAccessService,
                                    AssetAccessService assetAccessService,
                                    AssetClassRepository assetClassRepository,
                                    LogSheetAccessService logSheetAccessService,
                                    LogSheetEntryRepository logSheetEntryRepository,
                                    PlatformTransactionManager transactionManager,
                                    @Value("${app.reference-documents.max-file-size-bytes:52428800}") long maxFileSizeBytes) {
        this.documentRepository = documentRepository;
        this.linkRepository = linkRepository;
        this.storage = storage;
        this.templateService = templateService;
        this.formDefinitionService = formDefinitionService;
        this.formAccessService = formAccessService;
        this.assetAccessService = assetAccessService;
        this.assetClassRepository = assetClassRepository;
        this.logSheetAccessService = logSheetAccessService;
        this.logSheetEntryRepository = logSheetEntryRepository;
        this.transactionManager = transactionManager;
        this.maxFileSizeBytes = maxFileSizeBytes;
    }

    /** The thing a document is shown on. */
    public record Owner(ReferenceDocumentOwnerType type, Long id) {
        public Owner {
            Objects.requireNonNull(type, "owner type");
            if (id == null) {
                throw new IllegalArgumentException("ownerId is required.");
            }
        }
    }

    /** The management page's view of one owner: its name, whether the caller may change it, its list. */
    public record OwnerPage(Owner owner, String ownerName, boolean manageable, List<ReferenceDocumentDto> documents) {
    }

    /** A document to stream: its row (name, type, size) and the bytes. */
    public record OpenedDocument(ReferenceDocument document, Resource content) {
    }

    /** No such active document on this owner — the same answer whether it never existed or is elsewhere. */
    public static class DocumentNotFoundException extends RuntimeException {
        public DocumentNotFoundException() {
            super("Reference document not found.");
        }
    }

    public long maxFileSizeBytes() {
        return maxFileSizeBytes;
    }

    // ── Lists (callers have already checked the owner) ─────────────────────────────────────

    /** The active documents of these owners of one type, in display order. One query. */
    @Transactional(readOnly = true)
    public List<ReferenceDocumentDto> listFor(ReferenceDocumentOwnerType type, Collection<Long> ownerIds) {
        Set<Long> ids = new LinkedHashSet<>();
        if (ownerIds != null) {
            ownerIds.stream().filter(Objects::nonNull).forEach(ids::add);
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        List<ReferenceDocumentDto> result = new ArrayList<>();
        for (Object[] row : linkRepository.findActiveByOwners(type, ids)) {
            result.add(ReferenceDocumentDto.of((ReferenceDocument) row[1], (ReferenceDocumentLink) row[0]));
        }
        return result;
    }

    /**
     * What a round shows: its template's documents, then each asset's own, then each asset's
     * class's — three queries whatever the size of the round. The class is the one frozen on
     * the entry, the class the round's form was built from.
     */
    @Transactional(readOnly = true)
    public List<ReferenceDocumentDto> forRound(LogSheet sheet, Collection<LogSheetEntry> entries) {
        List<ReferenceDocumentDto> result = new ArrayList<>();
        if (sheet.getTemplateId() != null) {
            result.addAll(listFor(ReferenceDocumentOwnerType.TEMPLATE, List.of(sheet.getTemplateId())));
        }
        List<Long> assetIds = entries.stream().map(LogSheetEntry::getAssetId).filter(Objects::nonNull).distinct().toList();
        List<Long> classIds = entries.stream().map(LogSheetEntry::getClassId).filter(Objects::nonNull).distinct().toList();
        result.addAll(listFor(ReferenceDocumentOwnerType.ASSET, assetIds));
        result.addAll(listFor(ReferenceDocumentOwnerType.ASSET_CLASS, classIds));
        return result;
    }

    @Transactional(readOnly = true)
    public List<ReferenceDocumentDto> forForm(Long formId) {
        return formId == null ? List.of() : listFor(ReferenceDocumentOwnerType.FORM, List.of(formId));
    }

    // ── Reads that stream the bytes ─────────────────────────────────────────────────────────

    /**
     * A document of a round: the round must be visible to the caller (the same check as its
     * bundle and its asset history), and the document must be linked to the round's template,
     * to one of its assets, or to the class of one of them.
     */
    public OpenedDocument openForRound(Long logSheetId, Long documentId) {
        LogSheet sheet = logSheetAccessService.requireVisibleLogSheet(logSheetId);
        ReferenceDocument document = requireActive(documentId);
        boolean linked = false;
        for (ReferenceDocumentLink link : linkRepository.findByDocumentId(documentId)) {
            linked = switch (link.getOwnerType()) {
                case TEMPLATE -> link.getOwnerId().equals(sheet.getTemplateId());
                case ASSET -> logSheetEntryRepository.existsByLogSheetIdAndAssetId(sheet.getId(), link.getOwnerId());
                case ASSET_CLASS -> logSheetEntryRepository.existsByLogSheetIdAndClassId(sheet.getId(), link.getOwnerId());
                case FORM -> false;
            };
            if (linked) {
                break;
            }
        }
        if (!linked) {
            throw new DocumentNotFoundException();
        }
        return open(document);
    }

    /**
     * A document of a form: whoever may fill the form (its own fill rule), or whoever may manage
     * forms in the panel ({@code GET:/forms}), as the form's own pages allow.
     */
    public OpenedDocument openForForm(Long formId, Long documentId) {
        if (!SecurityUtils.hasPermission(PermissionCodes.GET_FORMS)) {
            formAccessService.requireFillableForm(SecurityUtils.currentUserId(), formId);
        } else {
            formDefinitionService.require(formId);
        }
        return openLinked(new Owner(ReferenceDocumentOwnerType.FORM, formId), documentId);
    }

    /**
     * A form's document seen from a filing's detail page: whoever may see that filing (its own read
     * rule, {@code GET:/form-submissions/{id}} plus its unit scope) may read the documents of the
     * form it belongs to — the same sentence the filing's fill page showed when it was written.
     */
    public OpenedDocument openForSubmission(Long submissionId, Long documentId) {
        Long formId = formAccessService.requireVisible(SecurityUtils.currentUserId(), submissionId)
                .getFormDefinitionId();
        return openLinked(new Owner(ReferenceDocumentOwnerType.FORM, formId), documentId);
    }

    /** A document seen from its owner's management page, under the owner's read rule. */
    public OpenedDocument openForOwner(Owner owner, Long documentId) {
        requireReadable(owner);
        return openLinked(owner, documentId);
    }

    // ── The management page ─────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public OwnerPage ownerPage(Owner owner) {
        String name = requireReadable(owner);
        return new OwnerPage(owner, name, canManage(owner), listFor(owner.type(), List.of(owner.id())));
    }

    /** Publishes a new document on this owner, last in its list. */
    public ReferenceDocumentDto upload(Owner owner, String title, String description,
                                       InputStream content, String originalFileName) throws IOException {
        requireManageable(owner);
        String fileName = cleanFileName(originalFileName);
        String cleanTitle = cleanTitle(title, fileName);
        String cleanDescription = cleanDescription(description);
        return storeThenRecord(content, stored -> {
            requireManageable(owner);
            ReferenceDocument document = documentRepository.save(
                    newDocument(stored, fileName, cleanTitle, cleanDescription, 1, null));
            ReferenceDocumentLink link = new ReferenceDocumentLink();
            link.setDocumentId(document.getId());
            link.setOwnerType(owner.type());
            link.setOwnerId(owner.id());
            link.setSortOrder(linkRepository.maxSortOrder(owner.type(), owner.id()) + 1);
            link.setCreatedAt(document.getUploadedAt());
            link = linkRepository.save(link);
            log.info("Reference document {} «{}» published on {} {} ({} bytes)", document.getId(), cleanTitle,
                    owner.type(), owner.id(), document.getSizeBytes());
            return ReferenceDocumentDto.of(document, link);
        });
    }

    /**
     * Publishes a new revision: a new row (revision + 1, superseding this one), every link of
     * the old row moved to it, the old row withdrawn. The caller must be able to manage every
     * owner the document is shown on, because all of them change. A blank title keeps the old one.
     */
    public ReferenceDocumentDto replace(Owner owner, Long documentId, String title, String description,
                                        InputStream content, String originalFileName) throws IOException {
        // Refused before the file is read; decided again, on the locked row, when it is recorded.
        requireReplaceable(owner, requireActive(documentId));
        String fileName = cleanFileName(originalFileName);
        String newTitle = title == null || title.isBlank() ? null : cleanTitle(title, fileName);
        String newDescription = cleanDescription(description);
        return storeThenRecord(content, stored -> {
            ReferenceDocument old = documentRepository.findByIdForUpdate(documentId)
                    .filter(ReferenceDocument::isActive)
                    .orElseThrow(DocumentNotFoundException::new);
            List<ReferenceDocumentLink> links = requireReplaceable(owner, old);
            ReferenceDocument next = documentRepository.save(newDocument(stored, fileName,
                    newTitle == null ? old.getTitle() : newTitle,
                    description == null ? old.getDescription() : newDescription,
                    old.getRevision() + 1, old.getId()));
            old.setActive(false);
            old.setUpdatedAt(next.getUploadedAt());
            ReferenceDocumentLink same = null;
            for (ReferenceDocumentLink link : links) {
                link.setDocumentId(next.getId());
                if (link.getOwnerType() == owner.type() && link.getOwnerId().equals(owner.id())) {
                    same = link;
                }
            }
            linkRepository.saveAll(links);
            log.info("Reference document {} replaced by {} (revision {}) on {} owner(s)", old.getId(), next.getId(),
                    next.getRevision(), links.size());
            return ReferenceDocumentDto.of(next, same);
        });
    }

    /** The document is shown on this owner, and the caller may change every owner it is shown on. */
    private List<ReferenceDocumentLink> requireReplaceable(Owner owner, ReferenceDocument document) {
        requireManageable(owner);
        List<ReferenceDocumentLink> links = linkRepository.findByDocumentId(document.getId());
        if (links.stream().noneMatch(l -> l.getOwnerType() == owner.type() && l.getOwnerId().equals(owner.id()))) {
            throw new DocumentNotFoundException();
        }
        for (ReferenceDocumentLink link : links) {
            requireManageable(new Owner(link.getOwnerType(), link.getOwnerId()));
        }
        return links;
    }

    /** Changes the title, the description and this owner's display order — never the bytes. */
    @Transactional
    public void updateDetails(Owner owner, Long documentId, String title, String description, Integer sortOrder) {
        requireManageable(owner);
        ReferenceDocumentLink link = linkRepository
                .findByOwnerTypeAndOwnerIdAndDocumentId(owner.type(), owner.id(), documentId)
                .orElseThrow(DocumentNotFoundException::new);
        ReferenceDocument document = documentRepository.findByIdForUpdate(documentId)
                .filter(ReferenceDocument::isActive)
                .orElseThrow(DocumentNotFoundException::new);
        document.setTitle(cleanTitle(title, document.getFileName()));
        document.setDescription(cleanDescription(description));
        document.setUpdatedAt(System.currentTimeMillis());
        if (sortOrder != null) {
            if (sortOrder < 0 || sortOrder > 9999) {
                throw new IllegalArgumentException("ترتیب نمایش باید بین ۰ و ۹۹۹۹ باشد.");
            }
            link.setSortOrder(sortOrder);
        }
    }

    /**
     * Takes the document off this owner. Shown nowhere else, it is withdrawn ({@code active =
     * false}); its row and its bytes stay as the record of what was published.
     */
    @Transactional
    public void withdraw(Owner owner, Long documentId) {
        requireManageable(owner);
        ReferenceDocumentLink link = linkRepository
                .findByOwnerTypeAndOwnerIdAndDocumentId(owner.type(), owner.id(), documentId)
                .orElseThrow(DocumentNotFoundException::new);
        linkRepository.delete(link);
        linkRepository.flush();
        if (linkRepository.countByDocumentId(documentId) == 0) {
            documentRepository.findByIdForUpdate(documentId).ifPresent(document -> {
                document.setActive(false);
                document.setUpdatedAt(System.currentTimeMillis());
            });
        }
        log.info("Reference document {} withdrawn from {} {}", documentId, owner.type(), owner.id());
    }

    // ── Access ──────────────────────────────────────────────────────────────────────────────

    /**
     * The owner's read rule — the same authority and scope its own panel page needs — and the
     * owner's display name. Throws {@link AccessDeniedException} or, for an owner that does not
     * exist, {@link IllegalArgumentException}.
     */
    public String requireReadable(Owner owner) {
        return switch (owner.type()) {
            case TEMPLATE -> {
                requirePermission(PermissionCodes.GET_LOG_SHEET_TEMPLATES);
                LogSheetTemplate template = templateService.requireVisible(owner.id());
                yield template.getName();
            }
            case FORM -> {
                requirePermission(PermissionCodes.GET_FORMS);
                FormDefinition form = formDefinitionService.require(owner.id());
                yield form.getTitle();
            }
            case ASSET -> {
                requirePermission(PermissionCodes.GET_ASSET_ENTRIES);
                AssetEntry asset = assetAccessService.requireVisible(owner.id());
                yield asset.getAssetCode() == null ? asset.getAssetName()
                        : asset.getAssetCode() + " — " + asset.getAssetName();
            }
            case ASSET_CLASS -> {
                requirePermission(PermissionCodes.GET_ASSET_CLASSES);
                AssetClass assetClass = assetClassRepository.findById(owner.id())
                        .orElseThrow(() -> new IllegalArgumentException("Asset class not found."));
                yield assetClass.getName();
            }
        };
    }

    /** Whether the caller may change this owner's documents; the owner must already be readable. */
    public boolean canManage(Owner owner) {
        if (!SecurityUtils.hasPermission(PermissionCodes.POST_REFERENCE_DOCUMENTS)) {
            return false;
        }
        return switch (owner.type()) {
            case TEMPLATE -> {
                if (!SecurityUtils.hasPermission(PermissionCodes.POST_LOG_SHEET_TEMPLATES_ID)) {
                    yield false;
                }
                try {
                    templateService.assertCanEditOrDelete(templateService.requireVisible(owner.id()));
                    yield true;
                } catch (AccessDeniedException e) {
                    yield false;
                }
            }
            case FORM -> SecurityUtils.hasPermission(PermissionCodes.POST_FORMS_ID);
            case ASSET -> SecurityUtils.hasPermission(PermissionCodes.POST_ASSET_ENTRIES_ID);
            case ASSET_CLASS -> SecurityUtils.hasPermission(PermissionCodes.POST_ASSET_CLASSES_ID);
        };
    }

    private void requireManageable(Owner owner) {
        requireReadable(owner);
        if (!canManage(owner)) {
            throw new AccessDeniedException("You may not change the documents of this " + owner.type() + ".");
        }
    }

    private static void requirePermission(String code) {
        if (!SecurityUtils.hasPermission(code)) {
            throw new AccessDeniedException("Missing permission " + code + ".");
        }
    }

    // ── Internals ───────────────────────────────────────────────────────────────────────────

    private OpenedDocument openLinked(Owner owner, Long documentId) {
        ReferenceDocument document = requireActive(documentId);
        if (linkRepository.findByOwnerTypeAndOwnerIdAndDocumentId(owner.type(), owner.id(), documentId).isEmpty()) {
            throw new DocumentNotFoundException();
        }
        return open(document);
    }

    private ReferenceDocument requireActive(Long documentId) {
        if (documentId == null) {
            throw new DocumentNotFoundException();
        }
        return documentRepository.findById(documentId)
                .filter(ReferenceDocument::isActive)
                .orElseThrow(DocumentNotFoundException::new);
    }

    private OpenedDocument open(ReferenceDocument document) {
        try {
            return new OpenedDocument(document, storage.open(document.getStorageKey()));
        } catch (NoSuchFileException e) {
            log.warn("Reference document {} has a row but no file at {}", document.getId(), document.getStorageKey());
            throw new DocumentNotFoundException();
        } catch (IOException e) {
            throw new IllegalStateException("Reference document could not be read.", e);
        }
    }

    /**
     * Streams the bytes into the store with no transaction open — a 50 MB file on its way to a bucket
     * must not hold a connection (issue R-48) — and then writes its rows in one. If that transaction
     * rolls back the file is removed: a row never names a missing file, and a file no row names is not
     * left behind. When it is not known whether it committed, the file stays.
     */
    private ReferenceDocumentDto storeThenRecord(InputStream content,
                                                 Function<ReferenceDocumentStorage.StoredDocument, ReferenceDocumentDto> record)
            throws IOException {
        if (content == null) {
            throw new ReferenceDocumentStorage.RejectedDocumentException("فایلی انتخاب نشده است.");
        }
        ReferenceDocumentStorage.StoredDocument stored = storage.store(content, maxFileSizeBytes);
        return new TransactionTemplate(transactionManager).execute(status -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int completion) {
                    if (completion == STATUS_ROLLED_BACK) {
                        storage.deleteQuietly(stored.storageKey());
                    }
                }
            });
            return record.apply(stored);
        });
    }

    private static ReferenceDocument newDocument(ReferenceDocumentStorage.StoredDocument stored, String fileName,
                                                 String title, String description, int revision, Long supersedes) {
        long now = System.currentTimeMillis();
        ReferenceDocument document = new ReferenceDocument();
        document.setTitle(title);
        document.setDescription(description);
        document.setFileName(fileName);
        document.setMimeType(stored.mimeType());
        document.setSizeBytes(stored.sizeBytes());
        document.setSha256(stored.sha256());
        document.setStorageKey(stored.storageKey());
        document.setRevision(revision);
        document.setSupersedesDocumentId(supersedes);
        document.setActive(true);
        document.setUploadedByUserId(SecurityUtils.currentUserId());
        document.setUploadedAt(now);
        document.setUpdatedAt(now);
        return document;
    }

    /** The uploaded name without any directory part, bounded; never used as a path. */
    static String cleanFileName(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            name = "document.pdf";
        }
        if (name.codePointCount(0, name.length()) > MAX_FILE_NAME) {
            name = name.substring(0, name.offsetByCodePoints(0, MAX_FILE_NAME - 4)) + ".pdf";
        }
        return name;
    }

    /** The title, or the file name without {@code .pdf} when none was given. */
    static String cleanTitle(String title, String fileName) {
        String value = title == null ? "" : title.strip();
        if (value.isEmpty()) {
            value = fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")
                    ? fileName.substring(0, fileName.length() - 4).strip() : fileName;
        }
        if (value.isEmpty()) {
            throw new IllegalArgumentException("عنوان سند الزامی است.");
        }
        if (value.codePointCount(0, value.length()) > MAX_TITLE) {
            throw new IllegalArgumentException("عنوان سند بلندتر از ۲۵۵ نویسه است.");
        }
        return value;
    }

    static String cleanDescription(String description) {
        String value = description == null ? "" : description.strip();
        if (value.isEmpty()) {
            return null;
        }
        if (value.codePointCount(0, value.length()) > MAX_DESCRIPTION) {
            throw new IllegalArgumentException("توضیح سند بلندتر از ۱۰۰۰ نویسه است.");
        }
        return value;
    }
}
