package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.AttachmentService;
import com.hnp.backendofflinefirst.service.AttachmentStorageService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.ObservedBlobStore;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.concurrent.DelegatingSecurityContextCallable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue R-48: an upload holds no database connection while its bytes are written, and what may change
 * in that gap is decided again before the row exists. Not transactional itself — the class is about
 * where the application's own transactions begin and end.
 */
@WithAppUser(roles = "ADMIN", authorities = {"CAP:SCOPE_PLANT_WIDE", "CAP:SUPERVISE_ANY_UNIT",
        "POST:/form-submissions/draft", "POST:/form-submissions/submit"})
class UploadOutsideTransactionIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired AttachmentService attachmentService;
    @Autowired AttachmentStorageService storageService;
    @Autowired AttachmentRepository attachments;
    @Autowired AppSettingsService settings;
    @Autowired FormSubmissionService submissions;
    @Autowired FormDefinitionService definitions;
    @Autowired FormFieldService fields;
    @Autowired OperationalUnitRepository units;
    @Autowired JdbcTemplate jdbc;

    private final String stamp = UUID.randomUUID().toString();
    private Long unitId;
    private Long formId;
    private Long filingId;
    private ObservedBlobStore store;

    @BeforeEach
    void seed() {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("up-" + stamp);
        unit.setName("Upload unit");
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        unitId = units.save(unit).getId();
        formId = definitions.create(stamp, "Upload form", null, List.of(unitId), true).getId();
        fields.create(formId, "photo", "Photo", "image", null, false, Map.of(), 1);
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(formId);
        draft.setReporterUnitId(unitId);
        draft.setLocalId(stamp);
        draft.setFormData(Map.of());
        filingId = submissions.upsertDraft(1L, draft, ActionSource.WEB).getSubmissionId();
        assertThat(filingId).isNotNull();
        store = new ObservedBlobStore(storageService);
    }

    @AfterEach
    void remove() {
        store.close();
        attachments.findAll().stream().filter(a -> filingId.equals(a.getFormSubmissionId()))
                .forEach(a -> storageService.delete(a.getStorageKey()));
        jdbc.update("DELETE FROM form_submissions WHERE id = ?", filingId);
        jdbc.update("DELETE FROM form_definitions WHERE id = ?", formId);
        units.deleteById(unitId);
    }

    @Test
    void noConnectionIsHeldWhileTheStoreIsWrittenOrRead() throws Exception {
        // Another connection changes the filing while the bytes are on their way. Were its row still
        // locked by the upload, this update would wait for ever.
        store.beforePut(() -> jdbc.update("UPDATE form_submissions SET updated_at = updated_at + 1 WHERE id = ?", filingId));
        Attachment row = upload(UUID.randomUUID().toString(), png(1));
        assertThat(attachmentService.download(row.getId()).content().getContentAsByteArray()).isEqualTo(png(1));

        assertThat(store.calls()).contains("put", "exists", "open");
        assertThat(store.insideTransaction()).isEmpty();
    }

    @Test
    void aFilingClosedWhileTheBytesTravelGetsNoFile() {
        String id = UUID.randomUUID().toString();
        store.beforePut(() -> jdbc.update("UPDATE form_submissions SET status = 'VOIDED' WHERE id = ?", filingId));
        assertThatThrownBy(() -> upload(id, png(1))).isInstanceOf(IllegalStateException.class);
        assertThat(attachments.findById(id)).isEmpty();
    }

    @Test
    void aRequestThatWouldBeRefusedStoresNothing() {
        jdbc.update("UPDATE form_submissions SET status = 'VOIDED' WHERE id = ?", filingId);
        assertThatThrownBy(() -> upload(UUID.randomUUID().toString(), png(1))).isInstanceOf(IllegalStateException.class);
        assertThat(store.calls()).doesNotContain("put");
    }

    @Test
    void oneIdSentTwiceAtOnceKeepsTheBytesItsRowDescribes() throws Exception {
        String id = UUID.randomUUID().toString();
        store.beforePut(meeting());

        List<Object> answers = together(() -> upload(id, png(1)), () -> upload(id, png(2)));

        Attachment row = attachments.findById(id).orElseThrow();
        assertThat(answers).allSatisfy(answer -> assertThat(((Attachment) answer).getSha256()).isEqualTo(row.getSha256()));
        assertThat(AttachmentStorageService.sha256Hex(storageService.read(row.getStorageKey()))).isEqualTo(row.getSha256());
    }

    @Test
    void twoFilesCannotBothTakeTheLastPlace() throws Exception {
        int ceiling = settings.getAttachmentLimits().maxImagesPerField();
        for (int i = 1; i < ceiling; i++) {
            upload(UUID.randomUUID().toString(), png(i));
        }
        store.beforePut(meeting());

        List<Object> answers = together(
                () -> upload(UUID.randomUUID().toString(), png(1)), () -> upload(UUID.randomUUID().toString(), png(2)));

        assertThat(answers).filteredOn(Attachment.class::isInstance).hasSize(1);
        assertThat(answers).filteredOn(IllegalStateException.class::isInstance).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE form_submission_id = ?", Integer.class, filingId))
                .isEqualTo(ceiling);
    }

    private Attachment upload(String id, byte[] content) throws Exception {
        return attachmentService.uploadForFormSubmission(id, filingId, "photo", content, 1, 1, null);
    }

    /** Both uploads are allowed before either has written its row. */
    private static ObservedBlobStore.BeforePut meeting() {
        CyclicBarrier barrier = new CyclicBarrier(2);
        return () -> barrier.await(10, TimeUnit.SECONDS);
    }

    /** Runs both at once; each answers with its result or with what it threw. */
    static List<Object> together(Callable<?> first, Callable<?> second) throws InterruptedException {
        List<Object> answers = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<?>> running = List.of(pool.submit(new DelegatingSecurityContextCallable<>(first)),
                    pool.submit(new DelegatingSecurityContextCallable<>(second)));
            for (Future<?> one : running) {
                try {
                    answers.add(one.get(20, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    answers.add(e.getCause());
                } catch (java.util.concurrent.TimeoutException e) {
                    throw new AssertionError("The two uploads block each other", e);
                }
            }
        }
        return answers;
    }

    private static byte[] png(int last) {
        byte[] out = new byte[64];
        System.arraycopy(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, out, 0, 8);
        out[63] = (byte) last;
        return out;
    }
}
