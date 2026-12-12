package com.hnp.backendofflinefirst.storage;

import com.hnp.backendofflinefirst.support.SeaweedFsTestStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@code app.storage.type} chooses exactly one store, and a wrong setting stops the start. */
class BlobStoreConfigTest {

    private final BlobStoreConfig config = new BlobStoreConfig();

    @TempDir
    Path tmp;

    @Test
    void theDefaultIsTheFilesystemAndReadsNoS3Setting() {
        StorageProperties properties = new StorageProperties();

        BlobStore store = config.attachmentBlobStore(StorageBackend.from(properties), tmp.toString());

        assertThat(store).isInstanceOf(FilesystemBlobStore.class);
        assertThat(((FilesystemBlobStore) store).root()).isEqualTo(tmp.toAbsolutePath().normalize());
    }

    @Test
    void onTheFilesystemEachNamespaceKeepsItsOwnDirectory() {
        try (StorageBackend backend = StorageBackend.from(new StorageProperties())) {
            BlobStore attachments = config.attachmentBlobStore(backend, tmp.resolve("attachments").toString());
            BlobStore documents = config.referenceDocumentBlobStore(backend, tmp.resolve("template-guides").toString());

            assertThat(((FilesystemBlobStore) attachments).root()).isEqualTo(tmp.resolve("attachments").toAbsolutePath());
            assertThat(((FilesystemBlobStore) documents).root()).isEqualTo(tmp.resolve("template-guides").toAbsolutePath());
        }
    }

    /**
     * The attachment orphan sweep deletes every file no attachment row names. A documents directory
     * inside the attachments directory — or the other way round — would lose every manual at the
     * next sweep, so the start refuses it and names both directories.
     */
    @Test
    void overlappingDirectoriesStopTheStart() {
        try (StorageBackend backend = StorageBackend.from(new StorageProperties())) {
            config.attachmentBlobStore(backend, tmp.resolve("data").toString());

            assertThatThrownBy(() -> config.referenceDocumentBlobStore(backend, tmp.resolve("data/guides").toString()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("overlap")
                    .hasMessageContaining("reference-documents/")
                    .hasMessageContaining("attachments/");
        }
        try (StorageBackend backend = StorageBackend.from(new StorageProperties())) {
            config.referenceDocumentBlobStore(backend, tmp.resolve("data/guides").toString());

            assertThatThrownBy(() -> config.attachmentBlobStore(backend, tmp.resolve("data").toString()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("overlap");
        }
        try (StorageBackend backend = StorageBackend.from(new StorageProperties())) {
            config.attachmentBlobStore(backend, tmp.resolve("same").toString());

            assertThatThrownBy(() -> config.referenceDocumentBlobStore(backend, tmp.resolve("same").toString()))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void s3PutsEachNamespaceInItsOwnFolderOfOneBucket() throws Exception {
        StorageProperties properties = s3Properties("/namespaces-" + System.nanoTime());
        String prefix = properties.getS3().getPrefix().substring(1) + "/";
        try (StorageBackend backend = StorageBackend.from(properties)) {
            BlobStore attachments = config.attachmentBlobStore(backend, tmp.resolve("a").toString());
            BlobStore documents = config.referenceDocumentBlobStore(backend, tmp.resolve("a").toString());

            assertThat(((S3BlobStore) attachments).prefix()).isEqualTo(prefix + "attachments/");
            assertThat(((S3BlobStore) documents).prefix()).isEqualTo(prefix + "reference-documents/");
            attachments.put("2026/12/12/photo.jpg", new byte[] {1}, "image/jpeg");
            documents.put("2026/12/12/manual.pdf", new byte[] {2}, "application/pdf");

            List<String> attachmentKeys = new ArrayList<>();
            attachments.forEach(blob -> attachmentKeys.add(blob.key()));
            assertThat(attachmentKeys).as("the attachment sweep's listing").containsExactly("2026/12/12/photo.jpg");
            assertThat(config.referenceDocumentStorageHealthIndicator(documents).health().getStatus().getCode())
                    .isEqualTo("UP");
        } finally {
            SeaweedFsTestStore.clear(prefix);
        }
    }

    private static StorageProperties s3Properties(String prefix) {
        StorageProperties properties = new StorageProperties();
        properties.setType("s3");
        StorageProperties.S3 s3 = properties.getS3();
        s3.setEndpoint(SeaweedFsTestStore.endpoint());
        s3.setBucket(SeaweedFsTestStore.BUCKET);
        s3.setAccessKey(SeaweedFsTestStore.ACCESS_KEY);
        s3.setSecretKey(SeaweedFsTestStore.SECRET_KEY);
        s3.setPrefix(prefix);
        return properties;
    }

    @Test
    void anUnknownTypeStopsTheStartAndNamesTheSetting() {
        StorageProperties properties = new StorageProperties();
        properties.setType("dual");

        assertThatThrownBy(() -> config.attachmentBlobStore(StorageBackend.from(properties), tmp.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.storage.type must be filesystem or s3")
                .hasMessageContaining("dual");
    }

    @Test
    void s3WithoutItsSettingsStopsTheStartAndListsThem() {
        StorageProperties properties = new StorageProperties();
        properties.setType("S3");

        assertThatThrownBy(() -> config.attachmentBlobStore(StorageBackend.from(properties), tmp.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.storage.s3.bucket")
                .hasMessageContaining("app.storage.s3.access-key")
                .hasMessageContaining("app.storage.s3.secret-key");
    }

    @Test
    void s3PutsTheAttachmentsUnderThePrefixAttachmentsFolder() throws Exception {
        StorageProperties properties = new StorageProperties();
        properties.setType("s3");
        StorageProperties.S3 s3 = properties.getS3();
        s3.setEndpoint(SeaweedFsTestStore.endpoint());
        s3.setBucket(SeaweedFsTestStore.BUCKET);
        s3.setAccessKey(SeaweedFsTestStore.ACCESS_KEY);
        s3.setSecretKey(SeaweedFsTestStore.SECRET_KEY);
        s3.setPrefix("/config-test");

        StorageBackend backend = StorageBackend.from(properties);
        BlobStore store = config.attachmentBlobStore(backend, tmp.toString());
        try {
            assertThat(store).isInstanceOf(S3BlobStore.class);
            assertThat(((S3BlobStore) store).prefix()).isEqualTo("config-test/attachments/");
            store.put("2026/12/08/c.jpg", new byte[] {1}, "image/jpeg");
            assertThat(SeaweedFsTestStore.keysUnder("config-test/")).contains("config-test/attachments/2026/12/08/c.jpg");
            assertThat(config.attachmentStorageHealthIndicator(store).health().getStatus().getCode()).isEqualTo("UP");
        } finally {
            backend.close();
        }
    }
}
