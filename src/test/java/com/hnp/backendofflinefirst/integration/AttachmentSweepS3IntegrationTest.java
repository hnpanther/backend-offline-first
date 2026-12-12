package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AttachmentKind;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.AttachmentStorageService;
import com.hnp.backendofflinefirst.service.AttachmentSweepService;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.storage.BlobStore;
import com.hnp.backendofflinefirst.storage.S3BlobStore;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.SeaweedFsTestStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.core.io.Resource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.InputStream;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The orphan sweep with attachments in a SeaweedFS bucket: it lists only this installation's
 * attachment prefix, deletes only what no row names and only past the grace period, and counts a
 * row whose object is missing. The bucket is shared with whatever else lives in it — another
 * installation, another owner of bytes — and none of that may be touched.
 *
 * <p>Not {@code @Transactional}, as {@link AttachmentSweepIntegrationTest} explains: the sweep runs
 * on its own thread and must see committed rows.
 */
class AttachmentSweepS3IntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PREFIX = "sweep-" + UUID.randomUUID() + "/";

    @DynamicPropertySource
    static void useSeaweedFs(DynamicPropertyRegistry registry) {
        SeaweedFsTestStore.useAsAttachmentStore(registry, PREFIX);
        registry.add("app.attachments.sweep.enabled", () -> "false");
    }

    @Autowired AttachmentSweepService sweepService;
    @Autowired AttachmentStorageService storageService;
    @Autowired BlobStore blobStore;
    @Autowired AttachmentRepository attachmentRepository;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired LogSheetGenerationService generationService;
    @Autowired HealthEndpoint healthEndpoint;

    private Long sheetId;
    private Long assetId;
    private int defaultGraceHours;

    @BeforeEach
    void setUp() {
        attachmentRepository.deleteAll();
        // The class shares one prefix: what an earlier test stored would be this test's orphan.
        SeaweedFsTestStore.clear(PREFIX);
        seedSheet();
        defaultGraceHours = sweepService.getGraceHours();
    }

    @AfterEach
    void restoreGrace() {
        ReflectionTestUtils.setField(sweepService, "graceHours", defaultGraceHours);
    }

    @Test
    void theApplicationStoresAttachmentsUnderItsPrefixAndIsReady() {
        assertThat(blobStore).isInstanceOf(S3BlobStore.class);
        assertThat(((S3BlobStore) blobStore).prefix()).isEqualTo(PREFIX + "attachments/");
        assertThat(healthEndpoint.healthForPath("readiness").getStatus().getCode()).isEqualTo("UP");
    }

    @Test
    void deletesAnOldUnreferencedObjectKeepsAReferencedOneAndNeverLeavesItsPrefix() throws Exception {
        String kept = storageService.store(UUID.randomUUID().toString(), png(), "image/png");
        String dropped = storageService.store(UUID.randomUUID().toString(), png(), "image/png");
        row(kept);
        String neighbourInstallation = "other-" + UUID.randomUUID() + "/attachments/2026/01/01/theirs.png";
        String neighbourOwner = PREFIX + "reference-documents/2026/01/01/guide.png";
        String neighbourImport = PREFIX + "imports/lookup-previews/1-guide.xlsx";
        try (S3Client s3 = SeaweedFsTestStore.client()) {
            for (String key : new String[] {neighbourInstallation, neighbourOwner, neighbourImport}) {
                s3.putObject(r -> r.bucket(SeaweedFsTestStore.BUCKET).key(key), RequestBody.fromBytes(png()));
            }
        }

        // Inside the grace period nothing goes, whatever no row names: an upload whose
        // transaction has not committed looks exactly like an orphan.
        ReflectionTestUtils.setField(sweepService, "graceHours", 1);
        sweepService.startSweep();
        awaitIdle();
        assertThat(storageService.exists(dropped)).isTrue();
        assertThat(sweepService.getProgress().getDeletedCount()).isZero();

        // Past it (zero hours here, since an object store cannot be back-dated), the orphan goes.
        Thread.sleep(1100);
        ReflectionTestUtils.setField(sweepService, "graceHours", 0);
        sweepService.startSweep();
        awaitIdle();

        assertThat(storageService.exists(kept)).isTrue();
        assertThat(storageService.exists(dropped)).isFalse();
        assertThat(sweepService.getProgress().getDeletedCount()).isEqualTo(1);
        assertThat(sweepService.getProgress().getScannedCount()).isEqualTo(2);
        assertThat(SeaweedFsTestStore.keysUnder(neighbourInstallation)).hasSize(1);
        assertThat(SeaweedFsTestStore.keysUnder(neighbourOwner)).hasSize(1);
        assertThat(SeaweedFsTestStore.keysUnder(neighbourImport)).hasSize(1);
    }

    @Test
    void countsARowWhoseObjectIsMissingAndTheEstimateDeletesNothing() throws Exception {
        String present = storageService.store(UUID.randomUUID().toString(), png(), "image/png");
        row(present);
        row("2026/01/01/" + UUID.randomUUID() + ".png");
        String orphan = storageService.store(UUID.randomUUID().toString(), png(), "image/png");
        Thread.sleep(1100);
        ReflectionTestUtils.setField(sweepService, "graceHours", 0);

        AttachmentSweepService.SweepEstimate estimate = sweepService.estimate();

        assertThat(estimate.rowsWithMissingFile()).isEqualTo(1);
        assertThat(estimate.orphanCount()).isEqualTo(1);
        assertThat(estimate.orphanBytes()).isEqualTo(png().length);
        assertThat(storageService.exists(orphan)).isTrue();
    }

    @Test
    void readsBackWhatItStoredWholeAndFromAnOffset() throws Exception {
        byte[] content = png();
        String key = storageService.store(UUID.randomUUID().toString(), content, "image/png");

        assertThat(storageService.read(key)).isEqualTo(content);
        Resource resource = storageService.resource(key);
        assertThat(resource.contentLength()).isEqualTo(content.length);
        try (InputStream in = resource.getInputStream()) {
            assertThat(in.skip(8)).isEqualTo(8);
            assertThat(in.readAllBytes()).isEqualTo(java.util.Arrays.copyOfRange(content, 8, content.length));
        }
    }

    private static byte[] png() {
        byte[] bytes = new byte[64];
        byte[] header = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(header, 0, bytes, 0, header.length);
        return bytes;
    }

    private void awaitIdle() throws InterruptedException {
        for (int i = 0; i < 200 && sweepService.isRunning(); i++) {
            Thread.sleep(50);
        }
        assertThat(sweepService.isRunning()).isFalse();
    }

    private void seedSheet() {
        long now = System.currentTimeMillis();
        long nano = System.nanoTime();

        OperationalUnit unit = new OperationalUnit();
        unit.setCode("S3SWEEP-BU-" + nano);
        unit.setName("S3 Sweep Unit");
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        unit = operationalUnitRepository.save(unit);

        Location location = new Location();
        location.setCode("S3SWEEP-LOC-" + nano);
        location.setName("S3 Sweep Hall");
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        location = locationRepository.save(location);

        SubFunction subFunction = new SubFunction();
        subFunction.setCode("S3SWEEP-SF-" + nano);
        subFunction.setName("S3 Sweep Sub");
        subFunction.setTag("NFC-S3SWEEP-" + nano);
        subFunction.setCreatedAt(now);
        subFunction.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(subFunction, AssetHierarchyService.SCOPE_LOCATION, location.getId());
        subFunction = hierarchyService.saveSubFunction(subFunction);

        AssetClass assetClass = new AssetClass();
        assetClass.setName("S3 Sweep Pump " + nano);
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        assetClass = assetClassRepository.save(assetClass);

        AssetEntry asset = new AssetEntry();
        asset.setAssetCode("S3SWEEP-A1-" + nano);
        asset.setAssetName("Pump");
        asset.setClassId(assetClass.getId());
        asset.setSubFunctionId(subFunction.getId());
        asset.setCreatedAt(now);
        asset.setUpdatedAt(now);
        assetId = assetEntryRepository.save(asset).getId();

        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("S3 Sweep Template " + nano);
        template.setScopeType(AssetHierarchyService.SCOPE_LOCATION);
        template.setScopeId(location.getId());
        template.setClassId(assetClass.getId());
        template.setOperationalUnitId(unit.getId());
        template.setGenerationMode(GenerationMode.MANUAL);
        template.setScheduleActive(false);
        template.setActive(true);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        template = templateRepository.save(template);

        sheetId = generationService.generateFromTemplate(template, GenerationMode.MANUAL, null, now).getId();
    }

    private void row(String storageKey) {
        Attachment a = new Attachment();
        a.setId(UUID.randomUUID().toString());
        a.setLogSheetId(sheetId);
        a.setAssetId(assetId);
        a.setFieldKey("pump_photo");
        a.setKind(AttachmentKind.IMAGE);
        a.setMimeType("image/png");
        a.setSizeBytes(64L);
        a.setStorageKey(storageKey);
        a.setUploadedAt(System.currentTimeMillis());
        attachmentRepository.save(a);
    }
}
