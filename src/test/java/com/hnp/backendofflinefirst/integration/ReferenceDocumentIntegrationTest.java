package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import com.hnp.backendofflinefirst.dto.FormDefinitionDto;
import com.hnp.backendofflinefirst.dto.LogSheetBundleDto;
import com.hnp.backendofflinefirst.dto.ReferenceDocumentDto;
import com.hnp.backendofflinefirst.entity.*;
import com.hnp.backendofflinefirst.repository.*;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.FormCatalogService;
import com.hnp.backendofflinefirst.service.LogSheetBundleService;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.storage.ReferenceDocumentStorage;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.TestPrincipals;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Reference documents (V60, roadmap §61 A) end to end: publishing, the headers every stream
 * carries, the rule that a document is read through its owner and only through an owner it is
 * linked to, replacing and withdrawing, the lists the round bundle and the form definition
 * carry, and what deleting an owner leaves behind.
 */
class ReferenceDocumentIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final byte[] PDF = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n"
            .getBytes(StandardCharsets.US_ASCII);

    private static final String MANAGE = "POST:/reference-documents";
    private static final String CLASS_READ = "GET:/asset-classes";
    private static final String CLASS_EDIT = "POST:/asset-classes/{id}";
    private static final String ASSET_READ = "GET:/asset-entries";

    @Autowired WebApplicationContext context;
    @Autowired ReferenceDocumentRepository documentRepository;
    @Autowired ReferenceDocumentLinkRepository linkRepository;
    @Autowired ReferenceDocumentStorage storage;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired LogSheetEntryRepository logSheetEntryRepository;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired FormDefinitionRepository formDefinitionRepository;
    @Autowired FormDefinitionUnitRepository formDefinitionUnitRepository;
    @Autowired FormSubmissionRepository formSubmissionRepository;
    @Autowired UserRepository userRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired LogSheetGenerationService generationService;
    @Autowired LogSheetBundleService bundleService;
    @Autowired FormCatalogService formCatalogService;
    @Autowired com.hnp.backendofflinefirst.service.AppSettingsService appSettings;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ── publishing and streaming ─────────────────────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ, CLASS_EDIT})
    void anUploadIsPublishedOnItsOwnerAndListedOnThePage() throws Exception {
        AssetClass assetClass = assetClass("Upload");

        mockMvc.perform(multipart("/reference-documents")
                        .file(new MockMultipartFile("file", "pump-manual.pdf", "application/pdf", PDF))
                        .param("ownerType", "ASSET_CLASS")
                        .param("ownerId", assetClass.getId().toString())
                        .param("title", "دفترچه پمپ")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        List<ReferenceDocumentDto> listed = linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId());
        assertThat(listed).singleElement().satisfies(d -> {
            assertThat(d.title()).isEqualTo("دفترچه پمپ");
            assertThat(d.fileName()).isEqualTo("pump-manual.pdf");
            assertThat(d.sizeBytes()).isEqualTo(PDF.length);
            assertThat(d.revision()).isEqualTo(1);
        });
        ReferenceDocument stored = documentRepository.findById(listed.get(0).id()).orElseThrow();
        assertThat(stored.getSha256()).hasSize(64);
        assertThat(stored.getUploadedByUserId()).isEqualTo(1L);

        mockMvc.perform(get("/reference-documents")
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("دفترچه پمپ")))
                .andExpect(content().string(containsString("data-reference-document")));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ, CLASS_EDIT})
    void anUploadThatIsNotAPdfIsRefusedWithAMessageAndLeavesNothing() throws Exception {
        AssetClass assetClass = assetClass("NotPdf");

        mockMvc.perform(multipart("/reference-documents")
                        .file(new MockMultipartFile("file", "evil.pdf", "application/pdf",
                                "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8)))
                        .param("ownerType", "ASSET_CLASS")
                        .param("ownerId", assetClass.getId().toString())
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .flash().attribute("errorMessage", "فقط فایل PDF، JPG یا PNG پذیرفته می‌شود."));

        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId())).isEmpty();
    }

    /**
     * A picture is published as what its bytes are, whatever it was called: a PNG named
     * «nameplate.pdf» is stored and served as image/png, listed with that type for the tablet,
     * and streamed with the same no-script headers as a PDF.
     */
    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ, CLASS_EDIT})
    void aPictureIsPublishedAndStreamedAsTheTypeItsBytesProve() throws Exception {
        AssetClass assetClass = assetClass("Picture");
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0};

        for (MockMultipartFile file : List.of(
                new MockMultipartFile("file", "nameplate.pdf", "application/pdf", png),
                new MockMultipartFile("file", "pid-sheet.jpg", "image/jpeg", jpeg))) {
            mockMvc.perform(multipart("/reference-documents").file(file)
                            .param("ownerType", "ASSET_CLASS")
                            .param("ownerId", assetClass.getId().toString())
                            .with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                            .flash().attribute("successMessage", "سند منتشر شد."));
        }

        List<ReferenceDocumentDto> listed = linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId());
        assertThat(listed).extracting(ReferenceDocumentDto::mimeType).containsExactly("image/png", "image/jpeg");
        ReferenceDocument stored = documentRepository.findById(listed.get(0).id()).orElseThrow();
        assertThat(stored.getStorageKey()).endsWith(".png");

        mockMvc.perform(get("/reference-documents/{id}/content", listed.get(0).id())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "sandbox"))
                .andExpect(content().bytes(png));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ, CLASS_EDIT})
    void anUploadOverTheLimitIsRefused() throws Exception {
        AssetClass assetClass = assetClass("Big");
        byte[] big = new byte[5000];
        System.arraycopy(PDF, 0, big, 0, PDF.length);

        mockMvc.perform(multipart("/reference-documents")
                        .file(new MockMultipartFile("file", "big.pdf", "application/pdf", big))
                        .param("ownerType", "ASSET_CLASS")
                        .param("ownerId", assetClass.getId().toString())
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .flash().attribute("errorMessage", containsString("حجم فایل")));

        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId())).isEmpty();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {CLASS_READ})
    void theStreamIsAPdfThatCannotRunAndIsNotKept() throws Exception {
        AssetClass assetClass = assetClass("Headers");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId(), "Manual");

        mockMvc.perform(get("/reference-documents/{id}/content", doc.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                // Exactly «sandbox»: the panel's own policy must not be written over it.
                .andExpect(header().stringValues("Content-Security-Policy", "sandbox"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")))
                // The bundled viewer asks for byte ranges only once the server says it may.
                .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
                .andExpect(content().bytes(PDF));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {CLASS_READ})
    void aRangeRequestIsAnsweredWithThatRangeOnly() throws Exception {
        // What lets the viewer show page 1 of a large manual before the rest has arrived.
        AssetClass assetClass = assetClass("Range");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId(), "Manual");

        mockMvc.perform(get("/reference-documents/{id}/content", doc.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString())
                        .header(HttpHeaders.RANGE, "bytes=0-4"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 0-4/" + PDF.length))
                .andExpect(content().bytes("%PDF-".getBytes(StandardCharsets.US_ASCII)));
    }

    // ── a document is read through an owner it is linked to ──────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {CLASS_READ})
    void aDocumentOfAnotherOwnerIsNotFoundThroughThisOne() throws Exception {
        AssetClass mine = assetClass("Mine");
        AssetClass other = assetClass("Other");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, other.getId(), "Other's manual");

        mockMvc.perform(get("/reference-documents/{id}/content", doc.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", mine.getId().toString()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/reference-documents/{id}/content", Long.MAX_VALUE)
                        .param("ownerType", "ASSET_CLASS").param("ownerId", mine.getId().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {ASSET_READ})
    void readingNeedsTheOwnersOwnReadAuthority() throws Exception {
        // ASSET_READ opens the page route, but a class's documents need GET:/asset-classes.
        AssetClass assetClass = assetClass("NoRead");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId(), "Manual");

        mockMvc.perform(get("/reference-documents/{id}/content", doc.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    void anAssetsDocumentsFollowTheAssetsUnitScope() throws Exception {
        Round round = round("Scope");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET, round.assetId(), "Asset manual");
        Authentication outsider = scopedUserWithoutUnits(Set.of(ASSET_READ));

        mockMvc.perform(get("/reference-documents/{id}/content", doc.getId())
                        .param("ownerType", "ASSET").param("ownerId", round.assetId().toString())
                        .with(authentication(outsider)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/log-sheets/{id}/documents/{documentId}", round.sheetId(), doc.getId())
                        .with(authentication(scopedUserWithoutUnits(Set.of("GET:/log-sheets/{id}")))))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/log-sheets/{id}", "GET:/api/log-sheets/{id}/bundle"})
    void aRoundOpensItsTemplatesItsAssetsAndItsClassesDocumentsAndNothingElse() throws Exception {
        Round round = round("Round");
        ReferenceDocument templateDoc = publish(ReferenceDocumentOwnerType.TEMPLATE, round.templateId(), "How to walk");
        ReferenceDocument assetDoc = publish(ReferenceDocumentOwnerType.ASSET, round.assetId(), "Nameplate");
        ReferenceDocument classDoc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, round.classId(), "Pump manual");
        ReferenceDocument elsewhere = publish(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass("Elsewhere").getId(), "Unrelated");

        for (ReferenceDocument doc : List.of(templateDoc, assetDoc, classDoc)) {
            mockMvc.perform(get("/log-sheets/{id}/documents/{documentId}", round.sheetId(), doc.getId()))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(PDF));
            mockMvc.perform(get("/api/log-sheets/{id}/documents/{documentId}", round.sheetId(), doc.getId()))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Security-Policy", "sandbox"));
        }
        mockMvc.perform(get("/log-sheets/{id}/documents/{documentId}", round.sheetId(), elsewhere.getId()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/log-sheets/{id}/documents/{documentId}", round.sheetId(), elsewhere.getId()))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"CAP:LOGSHEET_COMPLETE_WEB_ANY", "POST:/log-sheets/{id}/complete",
            "GET:/log-sheets/{id}/fill"})
    void theFillPageListsTheTemplatesDocumentsAndTheEditorTheAssetsAndItsClasss() throws Exception {
        // The fragment call must not reach a bean: its parameters are evaluated in restricted
        // mode (AGENTS.md #213), which is how this page first broke.
        Round round = round("Fill");
        ReferenceDocument templateDoc = publish(ReferenceDocumentOwnerType.TEMPLATE, round.templateId(), "How to walk");
        ReferenceDocument classDoc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, round.classId(), "Pump manual");
        LogSheet sheet = logSheetRepository.findById(round.sheetId()).orElseThrow();
        sheet.setStatus(com.hnp.backendofflinefirst.domain.LogSheetStatus.IN_PROGRESS);
        sheet.setDueAt(System.currentTimeMillis() + 3_600_000L);
        logSheetRepository.saveAndFlush(sheet);
        Long entryId = logSheetEntryRepository.findByLogSheetId(round.sheetId()).get(0).getId();

        mockMvc.perform(get("/log-sheets/{id}/fill", round.sheetId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("مستندات قالب")))
                .andExpect(content().string(containsString(
                        "/log-sheets/" + round.sheetId() + "/documents/" + templateDoc.getId())))
                .andExpect(content().string(containsString("id=\"referenceDocumentViewer\"")));
        mockMvc.perform(get("/log-sheets/{id}/entries/{entryId}/editor", round.sheetId(), entryId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("مستندات تجهیز")))
                .andExpect(content().string(containsString(
                        "/log-sheets/" + round.sheetId() + "/documents/" + classDoc.getId())));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/log-sheets/{id}"})
    void theDetailPageListsTheTemplatesEachClassesOnceAndEachAssetsOwnDocuments() throws Exception {
        // The review page used to list none: a supervisor checking a reading could not open the
        // manual the operator walked with. A picture is marked as one, so the viewer shows it as
        // an image rather than handing it to pdf.js.
        Round round = round("Detail");
        ReferenceDocument templateDoc = publish(ReferenceDocumentOwnerType.TEMPLATE, round.templateId(), "How to walk");
        ReferenceDocument classDoc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, round.classId(), "Pump manual");
        ReferenceDocument assetDoc = publish(ReferenceDocumentOwnerType.ASSET, round.assetId(), "Nameplate");
        ReferenceDocument stored = documentRepository.findById(assetDoc.getId()).orElseThrow();
        stored.setMimeType(ReferenceDocumentStorage.PNG);
        documentRepository.saveAndFlush(stored);
        String prefix = "/log-sheets/" + round.sheetId() + "/documents/";

        mockMvc.perform(get("/log-sheets/{id}", round.sheetId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("مستندات مرجع")))
                .andExpect(content().string(containsString("مستندات قالب")))
                .andExpect(content().string(containsString("مستندات کلاس")))
                .andExpect(content().string(containsString("مستندات تجهیز RefDoc Pump")))
                .andExpect(content().string(containsString(prefix + templateDoc.getId())))
                .andExpect(content().string(containsString(prefix + classDoc.getId())))
                .andExpect(content().string(containsString(prefix + assetDoc.getId())))
                .andExpect(content().string(containsString("data-document-type=\"image/png\"")))
                .andExpect(content().string(containsString("bi-file-earmark-image")))
                .andExpect(content().string(containsString("id=\"referenceDocumentViewer\"")));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/log-sheets/{id}"})
    void aDetailPageWithNoDocumentsHasNeitherTheSectionNorTheViewer() throws Exception {
        Round round = round("Bare");

        mockMvc.perform(get("/log-sheets/{id}", round.sheetId()))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("مستندات مرجع"))))
                .andExpect(content().string(not(containsString("id=\"referenceDocumentViewer\""))));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/form-submissions/{id}"})
    void aFilingShowsItsFormsDocumentsAndOpensThemThroughItsOwnReadRule() throws Exception {
        OperationalUnit unit = unit("Filing");
        FormDefinition definition = form("Filing", unit.getId());
        FormDefinition other = form("Other", unit.getId());
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.FORM, definition.getId(), "Permit guide");
        ReferenceDocument otherDoc = publish(ReferenceDocumentOwnerType.FORM, other.getId(), "Other guide");
        FormSubmission filing = filing(definition, unit);

        // No GET:/forms and no fill right: seeing the filing is what lets its reader open the guide.
        mockMvc.perform(get("/form-submissions/{id}", filing.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("مستندات فرم")))
                .andExpect(content().string(containsString(
                        "/form-submissions/" + filing.getId() + "/documents/" + doc.getId())))
                .andExpect(content().string(containsString("id=\"referenceDocumentViewer\"")));
        mockMvc.perform(get("/form-submissions/{id}/documents/{documentId}", filing.getId(), doc.getId()))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PDF))
                .andExpect(header().string("Content-Security-Policy", "sandbox"));
        // Another form's document is not found through this filing.
        mockMvc.perform(get("/form-submissions/{id}/documents/{documentId}", filing.getId(), otherDoc.getId()))
                .andExpect(status().isNotFound());
        // A unit-scoped reader outside the filing's unit cannot see the filing, so not its guide.
        mockMvc.perform(get("/form-submissions/{id}/documents/{documentId}", filing.getId(), doc.getId())
                        .with(authentication(scopedUserWithoutUnits(Set.of("GET:/form-submissions/{id}")))))
                .andExpect(status().isForbidden());
        // Without the filing's read authority the route is refused before anything is looked up:
        // the panel's usual refusal, a redirect back with the message, and no bytes.
        mockMvc.perform(get("/form-submissions/{id}/documents/{documentId}", filing.getId(), doc.getId())
                        .with(authentication(scopedUserWithoutUnits(Set.of("GET:/log-sheets/{id}")))))
                .andExpect(status().is3xxRedirection())
                .andExpect(content().bytes(new byte[0]));
    }

    @Test
    @WithAppUser(roles = "ADMIN")
    void theBundleCarriesTheListAndNeverTheBytes() {
        Round round = round("Bundle");
        publish(ReferenceDocumentOwnerType.TEMPLATE, round.templateId(), "How to walk");
        publish(ReferenceDocumentOwnerType.ASSET, round.assetId(), "Nameplate");
        publish(ReferenceDocumentOwnerType.ASSET_CLASS, round.classId(), "Pump manual");

        LogSheetBundleDto bundle = bundleService.buildFullBundle(round.sheetId());

        assertThat(bundle.getReferenceDocuments())
                .extracting(ReferenceDocumentDto::ownerType, ReferenceDocumentDto::title)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("TEMPLATE", "How to walk"),
                        org.assertj.core.groups.Tuple.tuple("ASSET", "Nameplate"),
                        org.assertj.core.groups.Tuple.tuple("ASSET_CLASS", "Pump manual"));
    }

    /** V83: off for the site, or a role without the capability — listed nowhere, opened nowhere. */
    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/log-sheets/{id}", "GET:/api/log-sheets/{id}/bundle",
            "GET:/api/forms/{id}", "POST:/form-submissions/draft"})
    void theSwitchClosesDocumentsOnTheTabletAndLeavesThePanelAlone() throws Exception {
        appSettings.saveTabletDocumentsEnabled(false);
        try {
            assertClosedOnTheTabletAndOpenInThePanel("Switch");
        } finally {
            // This class commits, so the switch would stay off for every test after it.
            appSettings.saveTabletDocumentsEnabled(true);
        }
    }

    @Test
    @WithAppUser(authorities = {"GET:/log-sheets/{id}", "GET:/api/log-sheets/{id}/bundle",
            "GET:/api/forms/{id}", "POST:/form-submissions/draft", "CAP:SCOPE_PLANT_WIDE"})
    void aRoleWithoutTheCapabilityOpensNoDocumentOnTheTablet() throws Exception {
        assertClosedOnTheTabletAndOpenInThePanel("Role");
    }

    private void assertClosedOnTheTabletAndOpenInThePanel(String name) throws Exception {
        Round round = round(name);
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.TEMPLATE, round.templateId(), "How to walk");
        FormDefinition form = form(name + " form", unit(name).getId());
        ReferenceDocument formDoc = publish(ReferenceDocumentOwnerType.FORM, form.getId(), "Permit guide");

        // Empty and not null: a tablet keeps the list it holds when the bundle carries none.
        assertThat(bundleService.buildFullBundle(round.sheetId()).getReferenceDocuments()).isNotNull().isEmpty();
        assertThat(formCatalogService.fillable(1L, form.getId())).singleElement()
                .satisfies(dto -> assertThat(dto.getReferenceDocuments()).isEmpty());
        var user = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .securityContext(org.springframework.security.core.context.SecurityContextHolder.getContext());
        mockMvc.perform(get("/api/log-sheets/{id}/documents/{documentId}", round.sheetId(), doc.getId()).with(user))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/forms/{id}/documents/{documentId}", form.getId(), formDoc.getId()).with(user))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/log-sheets/{id}/documents/{documentId}", round.sheetId(), doc.getId()).with(user))
                .andExpect(status().isOk());
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"POST:/form-submissions/draft"})
    void aFormsDocumentOpensForWhoeverMayFillItAndForNobodyElse() throws Exception {
        OperationalUnit unit = unit("Form");
        FormDefinition fillable = form("Fillable", unit.getId());
        FormDefinition unlinked = form("Unlinked", null);
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.FORM, fillable.getId(), "Permit guide");
        ReferenceDocument unlinkedDoc = publish(ReferenceDocumentOwnerType.FORM, unlinked.getId(), "Hidden guide");
        // Before any request: MockMvc clears this thread's security context when a request ends.
        List<FormDefinitionDto> catalogue = formCatalogService.fillable(1L, fillable.getId());
        assertThat(catalogue).singleElement().satisfies(dto -> assertThat(dto.getReferenceDocuments())
                .extracting(ReferenceDocumentDto::title).containsExactly("Permit guide"));

        mockMvc.perform(get("/forms/{id}/documents/{documentId}", fillable.getId(), doc.getId()))
                .andExpect(status().isOk());
        // A form with no filing unit cannot be filled, so its documents are not readable this way.
        mockMvc.perform(get("/forms/{id}/documents/{documentId}", unlinked.getId(), unlinkedDoc.getId()))
                .andExpect(status().isForbidden());
        // The form in the path decides: another form's document is not found through this one.
        mockMvc.perform(get("/forms/{id}/documents/{documentId}", fillable.getId(), unlinkedDoc.getId()))
                .andExpect(status().isNotFound());

    }

    // ── managing ─────────────────────────────────────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ})
    void managingNeedsTheRightToEditTheOwnerToo() throws Exception {
        AssetClass assetClass = assetClass("NoEdit");

        mockMvc.perform(multipart("/reference-documents")
                        .file(new MockMultipartFile("file", "m.pdf", "application/pdf", PDF))
                        .param("ownerType", "ASSET_CLASS")
                        .param("ownerId", assetClass.getId().toString())
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId())).isEmpty();
        mockMvc.perform(get("/reference-documents")
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("name=\"file\""))));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {CLASS_READ, CLASS_EDIT})
    void withoutTheManageAuthorityNothingCanBePublished() throws Exception {
        AssetClass assetClass = assetClass("NoManage");

        mockMvc.perform(multipart("/reference-documents")
                        .file(new MockMultipartFile("file", "m.pdf", "application/pdf", PDF))
                        .param("ownerType", "ASSET_CLASS")
                        .param("ownerId", assetClass.getId().toString())
                        .with(csrf()))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(302, 403));

        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId())).isEmpty();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ, CLASS_EDIT})
    void aReplacementIsANewRevisionAndTheOldBytesAreNoLongerServed() throws Exception {
        AssetClass first = assetClass("ReplaceA");
        AssetClass second = assetClass("ReplaceB");
        ReferenceDocument old = publish(ReferenceDocumentOwnerType.ASSET_CLASS, first.getId(), "Manual v1");
        link(old, ReferenceDocumentOwnerType.ASSET_CLASS, second.getId());
        byte[] v2 = (new String(PDF, StandardCharsets.US_ASCII) + "% v2\n").getBytes(StandardCharsets.US_ASCII);

        mockMvc.perform(multipart("/reference-documents/{id}/replace", old.getId())
                        .file(new MockMultipartFile("file", "manual-v2.pdf", "application/pdf", v2))
                        .param("ownerType", "ASSET_CLASS")
                        .param("ownerId", first.getId().toString())
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        ReferenceDocument reloadedOld = documentRepository.findById(old.getId()).orElseThrow();
        assertThat(reloadedOld.isActive()).isFalse();
        // Every owner the document was shown on now shows the new revision.
        for (AssetClass owner : List.of(first, second)) {
            assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, owner.getId())).singleElement().satisfies(d -> {
                assertThat(d.revision()).isEqualTo(2);
                assertThat(d.title()).isEqualTo("Manual v1");
                assertThat(d.fileName()).isEqualTo("manual-v2.pdf");
            });
        }
        Long newId = linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, first.getId()).get(0).id();
        assertThat(documentRepository.findById(newId).orElseThrow().getSupersedesDocumentId()).isEqualTo(old.getId());

        mockMvc.perform(get("/reference-documents/{id}/content", old.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", first.getId().toString()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/reference-documents/{id}/content", newId)
                        .param("ownerType", "ASSET_CLASS").param("ownerId", second.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().bytes(v2));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ, CLASS_EDIT})
    void withdrawingFromOneOwnerKeepsItOnTheOtherAndFromTheLastRetiresIt() throws Exception {
        AssetClass first = assetClass("WithdrawA");
        AssetClass second = assetClass("WithdrawB");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, first.getId(), "Shared");
        link(doc, ReferenceDocumentOwnerType.ASSET_CLASS, second.getId());

        withdraw(doc, first);
        assertThat(documentRepository.findById(doc.getId()).orElseThrow().isActive()).isTrue();
        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, first.getId())).isEmpty();
        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, second.getId())).hasSize(1);

        withdraw(doc, second);
        ReferenceDocument retired = documentRepository.findById(doc.getId()).orElseThrow();
        assertThat(retired.isActive()).isFalse();
        // The row and its bytes stay as the record of what was published.
        assertThat(storage.open(retired.getStorageKey()).exists()).isTrue();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {MANAGE, CLASS_READ, CLASS_EDIT})
    void detailsChangeTheTitleAndOrderButRefuseAnOrderOutOfBounds() throws Exception {
        AssetClass assetClass = assetClass("Details");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId(), "Old title");

        mockMvc.perform(post("/reference-documents/{id}/details", doc.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString())
                        .param("title", "New title").param("description", "Section 4").param("sortOrder", "7")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId())).singleElement()
                .satisfies(d -> assertThat(d.title()).isEqualTo("New title"));
        assertThat(linkRepository.findByOwnerTypeAndOwnerIdAndDocumentId(
                ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId(), doc.getId()).orElseThrow().getSortOrder())
                .isEqualTo(7);

        mockMvc.perform(post("/reference-documents/{id}/details", doc.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", assetClass.getId().toString())
                        .param("title", "Ignored").param("sortOrder", "10000")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .flash().attribute("errorMessage", containsString("ترتیب نمایش")));
        assertThat(documentRepository.findById(doc.getId()).orElseThrow().getTitle()).isEqualTo("New title");
    }

    // ── what deleting an owner, or a user, leaves ────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"POST:/asset-classes/{id}/delete"})
    void deletingAnOwnerRemovesItsLinksAndRetiresADocumentLeftWithNone() throws Exception {
        AssetClass doomed = assetClass("Doomed");
        AssetClass kept = assetClass("Kept");
        ReferenceDocument only = publish(ReferenceDocumentOwnerType.ASSET_CLASS, doomed.getId(), "Only here");
        ReferenceDocument shared = publish(ReferenceDocumentOwnerType.ASSET_CLASS, doomed.getId(), "Shared");
        link(shared, ReferenceDocumentOwnerType.ASSET_CLASS, kept.getId());

        mockMvc.perform(post("/asset-classes/{id}/delete", doomed.getId()).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(assetClassRepository.existsById(doomed.getId())).isFalse();
        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, doomed.getId())).isEmpty();
        assertThat(documentRepository.findById(only.getId()).orElseThrow().isActive()).isFalse();
        assertThat(documentRepository.findById(shared.getId()).orElseThrow().isActive()).isTrue();
        assertThat(linkedTo(ReferenceDocumentOwnerType.ASSET_CLASS, kept.getId())).hasSize(1);
    }

    @Test
    void aUserWhoPublishedADocumentIsReferencedAndCannotBeHardDeleted() {
        User uploader = user("ref-uploader");
        ReferenceDocument doc = publish(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass("Uploader").getId(), "Theirs");
        doc.setUploadedByUserId(uploader.getId());
        documentRepository.saveAndFlush(doc);

        assertThat(userRepository.isReferencedAnywhere(uploader.getId())).isTrue();
    }

    // ── fixtures ─────────────────────────────────────────────────────────────────────────────

    private record Round(Long sheetId, Long templateId, Long assetId, Long classId) {
    }

    private void withdraw(ReferenceDocument doc, AssetClass owner) throws Exception {
        mockMvc.perform(post("/reference-documents/{id}/withdraw", doc.getId())
                        .param("ownerType", "ASSET_CLASS").param("ownerId", owner.getId().toString())
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    private List<ReferenceDocumentDto> linkedTo(ReferenceDocumentOwnerType type, Long ownerId) {
        return linkRepository.findActiveByOwners(type, Set.of(ownerId)).stream()
                .map(row -> ReferenceDocumentDto.of((ReferenceDocument) row[1], (ReferenceDocumentLink) row[0]))
                .toList();
    }

    /** A published document written straight to the store and the tables, bypassing the panel. */
    private ReferenceDocument publish(ReferenceDocumentOwnerType type, Long ownerId, String title) {
        try {
            ReferenceDocumentStorage.StoredDocument stored = storage.store(new ByteArrayInputStream(PDF), 10_000);
            long now = System.currentTimeMillis();
            ReferenceDocument doc = new ReferenceDocument();
            doc.setTitle(title);
            doc.setFileName(title.replace(' ', '-') + ".pdf");
            doc.setMimeType(ReferenceDocumentStorage.PDF);
            doc.setSizeBytes(stored.sizeBytes());
            doc.setSha256(stored.sha256());
            doc.setStorageKey(stored.storageKey());
            doc.setRevision(1);
            doc.setActive(true);
            doc.setUploadedAt(now);
            doc.setUpdatedAt(now);
            doc = documentRepository.saveAndFlush(doc);
            link(doc, type, ownerId);
            return doc;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void link(ReferenceDocument doc, ReferenceDocumentOwnerType type, Long ownerId) {
        ReferenceDocumentLink link = new ReferenceDocumentLink();
        link.setDocumentId(doc.getId());
        link.setOwnerType(type);
        link.setOwnerId(ownerId);
        link.setSortOrder(0);
        link.setCreatedAt(System.currentTimeMillis());
        linkRepository.saveAndFlush(link);
    }

    private AssetClass assetClass(String name) {
        long now = System.currentTimeMillis();
        AssetClass assetClass = new AssetClass();
        assetClass.setName("RefDoc " + name + " " + UUID.randomUUID());
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        return assetClassRepository.saveAndFlush(assetClass);
    }

    private OperationalUnit unit(String name) {
        long now = System.currentTimeMillis();
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("RD-" + name + "-" + System.nanoTime());
        unit.setName("RefDoc " + name);
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        return operationalUnitRepository.saveAndFlush(unit);
    }

    private FormDefinition form(String name, Long unitId) {
        long now = System.currentTimeMillis();
        FormDefinition definition = new FormDefinition();
        definition.setCode("refdoc-" + name.toLowerCase() + "-" + UUID.randomUUID());
        definition.setTitle("RefDoc " + name);
        definition.setActive(true);
        definition.setCreatedAt(now);
        definition.setUpdatedAt(now);
        definition = formDefinitionRepository.saveAndFlush(definition);
        if (unitId != null) {
            FormDefinitionUnit link = new FormDefinitionUnit();
            link.setFormDefinitionId(definition.getId());
            link.setOperationalUnitId(unitId);
            formDefinitionUnitRepository.saveAndFlush(link);
        }
        return definition;
    }

    private FormSubmission filing(FormDefinition definition, OperationalUnit unit) {
        long at = System.currentTimeMillis();
        FormSubmission submission = new FormSubmission();
        submission.setFormDefinitionId(definition.getId());
        submission.setStatus(com.hnp.backendofflinefirst.domain.FormSubmissionStatus.SUBMITTED);
        submission.setReporterUnitId(unit.getId());
        submission.setSubjectUnitId(unit.getId());
        submission.setSource(com.hnp.backendofflinefirst.domain.ActionSource.WEB);
        submission.setCreatedAt(at);
        submission.setUpdatedAt(at);
        submission.setSubmittedAt(at);
        return formSubmissionRepository.saveAndFlush(submission);
    }

    /** A template with one asset of one class, and a round generated from it. */
    private Round round(String name) {
        long now = System.currentTimeMillis();
        long nano = System.nanoTime();
        OperationalUnit unit = unit(name);

        Location location = new Location();
        location.setCode("RD-LOC-" + nano);
        location.setName("RefDoc Hall");
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        location = locationRepository.saveAndFlush(location);

        AssetClass assetClass = assetClass(name);

        SubFunction subFunction = new SubFunction();
        subFunction.setCode("RD-SF-" + nano);
        subFunction.setName("RefDoc Sub");
        subFunction.setTag("NFC-RD-" + nano);
        subFunction.setCreatedAt(now);
        subFunction.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(subFunction, AssetHierarchyService.SCOPE_LOCATION, location.getId());
        subFunction = hierarchyService.saveSubFunction(subFunction);

        AssetEntry asset = new AssetEntry();
        asset.setAssetCode("RD-A-" + nano);
        asset.setAssetName("RefDoc Pump");
        asset.setClassId(assetClass.getId());
        asset.setSubFunctionId(subFunction.getId());
        asset.setCreatedAt(now);
        asset.setUpdatedAt(now);
        asset = assetEntryRepository.saveAndFlush(asset);

        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("RefDoc Template " + nano);
        template.setScopeType(AssetHierarchyService.SCOPE_LOCATION);
        template.setScopeId(location.getId());
        template.setClassId(assetClass.getId());
        template.setOperationalUnitId(unit.getId());
        template.setGenerationMode(GenerationMode.MANUAL);
        template.setScheduleActive(false);
        template.setActive(true);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        template = templateRepository.saveAndFlush(template);

        LogSheet sheet = generationService.generateFromTemplate(template, GenerationMode.MANUAL, null, now);
        assertThat(logSheetEntryRepository.findByLogSheetId(sheet.getId()))
                .singleElement().satisfies(e -> assertThat(e.getClassId()).isEqualTo(assetClass.getId()));
        return new Round(sheet.getId(), template.getId(), asset.getId(), assetClass.getId());
    }

    private User user(String prefix) {
        long now = System.currentTimeMillis();
        User user = new User();
        user.setUsername(prefix + "-" + System.nanoTime());
        user.setPersonnelCode("PC-" + UUID.randomUUID());
        user.setFullName("RefDoc User");
        user.setPasswordHash("{noop}x");
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return userRepository.saveAndFlush(user);
    }

    /** A SUPERVISOR over a real user row that belongs to no unit: it sees nothing unit-scoped. */
    private Authentication scopedUserWithoutUnits(Set<String> authorities) {
        AppUserDetails principal = TestPrincipals.of(user("ref-scoped"), Set.of("SUPERVISOR"), authorities);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }
}
