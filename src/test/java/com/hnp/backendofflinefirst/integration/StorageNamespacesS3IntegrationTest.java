package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.LookupImportMode;
import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import com.hnp.backendofflinefirst.dto.ReferenceDocumentDto;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.LookupList;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.service.LookupImportService;
import com.hnp.backendofflinefirst.service.LookupListService;
import com.hnp.backendofflinefirst.service.ReferenceDocumentService;
import com.hnp.backendofflinefirst.service.importjob.ImportFileStorageService;
import com.hnp.backendofflinefirst.storage.BlobStore;
import com.hnp.backendofflinefirst.storage.S3BlobStore;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.SeaweedFsTestStore;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Roadmap §63 with {@code app.storage.type=s3}: every kind of file the application keeps goes to
 * its own folder of the one bucket — reference documents to {@code <prefix>reference-documents/},
 * import jobs and lookup previews to {@code <prefix>imports/} — and nothing is written to the local
 * directories those namespaces use on the filesystem.
 */
class StorageNamespacesS3IntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PREFIX = "namespaces-" + UUID.randomUUID() + "/";

    private static final byte[] PDF = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n"
            .getBytes(StandardCharsets.US_ASCII);

    @DynamicPropertySource
    static void useSeaweedFs(DynamicPropertyRegistry registry) {
        SeaweedFsTestStore.useAsAttachmentStore(registry, PREFIX);
        registry.add("app.attachments.sweep.enabled", () -> "false");
    }

    @Autowired @Qualifier("referenceDocumentBlobStore") BlobStore referenceDocumentStore;
    @Autowired @Qualifier("importBlobStore") BlobStore importStore;
    @Autowired ReferenceDocumentService referenceDocumentService;
    @Autowired ImportFileStorageService importFiles;
    @Autowired LookupListService lookupListService;
    @Autowired LookupImportService lookupImportService;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired HealthEndpoint healthEndpoint;

    @AfterEach
    void clearBucket() {
        SeaweedFsTestStore.clear(PREFIX);
    }

    @Test
    void eachNamespaceIsItsOwnFolderOfTheBucketAndReportsItsReadiness() {
        assertThat(((S3BlobStore) referenceDocumentStore).prefix()).isEqualTo(PREFIX + "reference-documents/");
        assertThat(((S3BlobStore) importStore).prefix()).isEqualTo(PREFIX + "imports/");
        for (String component : List.of("attachmentStorage", "referenceDocumentStorage", "importStorage")) {
            assertThat(healthEndpoint.healthForPath(component)).as(component).isNotNull();
            assertThat(healthEndpoint.healthForPath(component).getStatus().getCode()).as(component).isEqualTo("UP");
        }
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"POST:/reference-documents", "GET:/asset-classes", "POST:/asset-classes/{id}"})
    void aReferenceDocumentIsStoredInTheBucketAndReadBackThroughItsOwner() throws Exception {
        AssetClass assetClass = assetClass();
        ReferenceDocumentService.Owner owner =
                new ReferenceDocumentService.Owner(ReferenceDocumentOwnerType.ASSET_CLASS, assetClass.getId());

        ReferenceDocumentDto published = referenceDocumentService.upload(owner, "دفترچه", null,
                new ByteArrayInputStream(PDF), "manual.pdf");

        List<String> keys = SeaweedFsTestStore.keysUnder(PREFIX + "reference-documents/");
        assertThat(keys).singleElement().satisfies(key -> assertThat(key).endsWith(".pdf"));
        ReferenceDocumentService.OpenedDocument opened = referenceDocumentService.openForOwner(owner, published.id());
        try (InputStream in = opened.content().getInputStream()) {
            assertThat(in.readAllBytes()).isEqualTo(PDF);
        }
        assertThat(opened.content().contentLength()).isEqualTo(PDF.length);
    }

    @Test
    void anImportJobFileIsStoredInTheBucketAndFetchedToATemporary() throws Exception {
        Path staged = Files.createTempFile("namespaces-", ".xlsx");
        Path fetched = null;
        try {
            byte[] workbook = xlsx(List.of("code", "label"), List.of(List.of("A1", "x")));
            Files.write(staged, workbook);
            String key = importFiles.store("job-" + UUID.randomUUID(), "assets list.xlsx", staged);

            assertThat(key).doesNotContain("/").endsWith("-assets_list.xlsx");
            assertThat(SeaweedFsTestStore.keysUnder(PREFIX + "imports/")).containsExactly(PREFIX + "imports/" + key);
            assertThat(importFiles.exists(key)).isTrue();
            fetched = importFiles.fetch(key);
            assertThat(Files.readAllBytes(fetched)).isEqualTo(workbook);

            importFiles.deleteQuietly(key);
            assertThat(importFiles.exists(key)).isFalse();
            assertThatThrownBy(() -> importFiles.fetch(key)).isInstanceOf(NoSuchFileException.class);
        } finally {
            Files.deleteIfExists(staged);
            importFiles.deleteTemporary(fetched);
        }
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/lookup-lists", "POST:/lookup-lists/{id}/import"})
    void aLookupPreviewIsKeptInTheBucketUntilItIsDiscarded() throws Exception {
        String tag = Long.toString(System.nanoTime(), 36).toUpperCase();
        LookupList list = lookupListService.createList("s3_" + tag, "پرسنل", null, null);
        byte[] workbook = xlsx(List.of("code", "label"), List.of(List.of("P1", "نفر ۱"), List.of("P2", "نفر ۲")));

        String token = lookupImportService.store(list.getId(), new MockMultipartFile("file", "personnel.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbook));

        String folder = PREFIX + "imports/lookup-previews/";
        assertThat(SeaweedFsTestStore.keysUnder(folder)).containsExactlyInAnyOrder(
                folder + list.getId() + "-" + token + ".xlsx", folder + list.getId() + "-" + token + ".name");
        LookupImportService.Preview preview = lookupImportService.preview(list.getId(), token, LookupImportMode.ADD_UPDATE);
        assertThat(preview.fileName()).isEqualTo("personnel.xlsx");
        assertThat(preview.counts().added()).isEqualTo(2);

        lookupImportService.discard(list.getId(), token);

        assertThat(SeaweedFsTestStore.keysUnder(folder)).isEmpty();
        assertThatThrownBy(() -> lookupImportService.preview(list.getId(), token, LookupImportMode.ADD_UPDATE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expired");
    }

    private AssetClass assetClass() {
        long now = System.currentTimeMillis();
        AssetClass assetClass = new AssetClass();
        assetClass.setName("Namespaces " + UUID.randomUUID());
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        return assetClassRepository.saveAndFlush(assetClass);
    }

    private static byte[] xlsx(List<String> headers, List<List<String>> rows) throws Exception {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("items");
            Row head = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) {
                head.createCell(i).setCellValue(headers.get(i));
            }
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < rows.get(r).size(); c++) {
                    row.createCell(c).setCellValue(rows.get(r).get(c));
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
