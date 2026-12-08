package com.hnp.backendofflinefirst.storage;

import com.hnp.backendofflinefirst.support.SeaweedFsTestStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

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

        BlobStore store = config.attachmentBlobStore(properties, tmp.toString());

        assertThat(store).isInstanceOf(FilesystemBlobStore.class);
        assertThat(((FilesystemBlobStore) store).root()).isEqualTo(tmp.toAbsolutePath().normalize());
    }

    @Test
    void anUnknownTypeStopsTheStartAndNamesTheSetting() {
        StorageProperties properties = new StorageProperties();
        properties.setType("dual");

        assertThatThrownBy(() -> config.attachmentBlobStore(properties, tmp.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.storage.type must be filesystem or s3")
                .hasMessageContaining("dual");
    }

    @Test
    void s3WithoutItsSettingsStopsTheStartAndListsThem() {
        StorageProperties properties = new StorageProperties();
        properties.setType("S3");

        assertThatThrownBy(() -> config.attachmentBlobStore(properties, tmp.toString()))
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

        BlobStore store = config.attachmentBlobStore(properties, tmp.toString());
        try {
            assertThat(store).isInstanceOf(S3BlobStore.class);
            assertThat(((S3BlobStore) store).prefix()).isEqualTo("config-test/attachments/");
            store.put("2026/12/08/c.jpg", new byte[] {1}, "image/jpeg");
            assertThat(SeaweedFsTestStore.keysUnder("config-test/")).contains("config-test/attachments/2026/12/08/c.jpg");
            assertThat(config.attachmentStorageHealthIndicator(store).health().getStatus().getCode()).isEqualTo("UP");
        } finally {
            ((S3BlobStore) store).close();
        }
    }
}
