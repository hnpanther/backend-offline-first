package com.hnp.backendofflinefirst.storage;

import com.hnp.backendofflinefirst.support.SeaweedFsTestStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The contract on SeaweedFS, plus what only an object store can get wrong: the prefix that keeps
 * installations apart, a start against a bucket that is not there or a key that is refused, and a
 * store that does not answer being an error rather than a missing file.
 */
class S3BlobStoreContractTest extends BlobStoreContractTest {

    private String prefix;
    private S3BlobStore store;

    @BeforeEach
    void setUp() {
        prefix = "contract-" + UUID.randomUUID() + "/attachments/";
        store = new S3BlobStore(SeaweedFsTestStore.client(), SeaweedFsTestStore.BUCKET, prefix);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    @Override
    protected BlobStore store() {
        return store;
    }

    @Test
    void anObjectIsAtThePrefixFollowedByTheRowsKey() throws Exception {
        store.put("2026/12/08/a.jpg", new byte[] {1, 2, 3}, "image/jpeg");

        assertThat(SeaweedFsTestStore.keysUnder(prefix)).containsExactly(prefix + "2026/12/08/a.jpg");
        try (S3Client s3 = SeaweedFsTestStore.client()) {
            var head = s3.headObject(r -> r.bucket(SeaweedFsTestStore.BUCKET).key(prefix + "2026/12/08/a.jpg"));
            assertThat(head.contentType()).isEqualTo("image/jpeg");
            assertThat(head.contentLength()).isEqualTo(3);
        }
    }

    @Test
    void theListingSeesOnlyItsOwnPrefix() throws Exception {
        String otherPrefix = "contract-" + UUID.randomUUID() + "/attachments/";
        try (S3BlobStore other = new S3BlobStore(SeaweedFsTestStore.client(), SeaweedFsTestStore.BUCKET, otherPrefix)) {
            other.put("2026/12/08/theirs.jpg", new byte[] {1}, "image/jpeg");
            store.put("2026/12/08/mine.jpg", new byte[] {2}, "image/jpeg");

            List<String> mine = new ArrayList<>();
            store.forEach(blob -> mine.add(blob.key()));

            assertThat(mine).containsExactly("2026/12/08/mine.jpg");
            assertThat(store.exists("2026/12/08/theirs.jpg")).isFalse();
        }
    }

    /**
     * A refusal is the store answering — a type its upload policy forbids (AGENTS.md #274), a key
     * it will not take — and retrying later would not help, so it is not «unavailable».
     */
    @Test
    void aRefusalByTheStoreIsAnErrorButNotUnavailable() {
        try (S3BlobStore refused = new S3BlobStore(SeaweedFsTestStore.client(SeaweedFsTestStore.endpoint(),
                SeaweedFsTestStore.ACCESS_KEY, "not-the-secret"), SeaweedFsTestStore.BUCKET, prefix)) {
            assertThatThrownBy(() -> refused.put("2026/12/08/a.jpg", new byte[] {1}, "image/jpeg"))
                    .isInstanceOf(IOException.class)
                    .isNotInstanceOf(StorageUnavailableException.class);
        }
    }

    @Test
    void aSharedClientIsNotClosedByANamespaceStore() throws Exception {
        try (S3Client shared = SeaweedFsTestStore.client()) {
            S3BlobStore first = new S3BlobStore(shared, SeaweedFsTestStore.BUCKET, prefix + "one/", false);
            first.close();
            S3BlobStore second = new S3BlobStore(shared, SeaweedFsTestStore.BUCKET, prefix + "two/", false);
            second.put("2026/12/12/a.pdf", new byte[] {1}, "application/pdf");
            assertThat(second.exists("2026/12/12/a.pdf")).isTrue();
        }
    }

    @Test
    void openingAKeyWithNothingThereIsNoSuchFile() {
        assertThatThrownBy(() -> store.open("2026/12/08/none.jpg")).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void aStreamClosedBeforeItsEndDoesNotReadTheRest() throws Exception {
        byte[] content = new byte[3 * 1024 * 1024];
        store.put("2026/12/08/long.mp4", content, "video/mp4");

        long started = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            try (InputStream in = store.open("2026/12/08/long.mp4").getInputStream()) {
                assertThat(in.readNBytes(16)).hasSize(16);
            }
        }
        // Twenty 3 MB drains would be 60 MB; aborted, they are twenty short requests.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
        // The pool is not left with a broken connection: the next request is served.
        assertThat(store.exists("2026/12/08/long.mp4")).isTrue();
    }

    /**
     * The call limit is on the wait for a download's headers, never on its body: a video watched
     * on a slow link is read for longer than {@link S3BlobStore#CALL_TIMEOUT} and must not be cut.
     */
    @Test
    void aDownloadReadForLongerThanTheCallLimitIsNotCut() throws Exception {
        byte[] content = new byte[256 * 1024];
        new java.util.Random(11).nextBytes(content);
        store.put("2026/12/08/slow.mp4", content, "video/mp4");

        try (InputStream in = store.open("2026/12/08/slow.mp4").getInputStream()) {
            byte[] head = in.readNBytes(1024);
            Thread.sleep(S3BlobStore.CALL_TIMEOUT.plusSeconds(1).toMillis());
            byte[] rest = in.readAllBytes();
            assertThat(head.length + rest.length).isEqualTo(content.length);
            assertThat(rest).isEqualTo(java.util.Arrays.copyOfRange(content, 1024, content.length));
        }
    }

    @Test
    void aPrefixIsNormalisedToOneTrailingSlash() {
        assertThat(S3BlobStore.normalisePrefix(null)).isEmpty();
        assertThat(S3BlobStore.normalisePrefix("  ")).isEmpty();
        assertThat(S3BlobStore.normalisePrefix("logsheet")).isEqualTo("logsheet/");
        assertThat(S3BlobStore.normalisePrefix("/logsheet/")).isEqualTo("logsheet/");
        assertThat(S3BlobStore.normalisePrefix("plant-a/logsheet")).isEqualTo("plant-a/logsheet/");
    }

    @Test
    void aKeyWithABackslashOrAnEmptySegmentIsRefused() {
        for (String key : List.of("/2026/a.jpg", "2026//a.jpg", "2026/./a.jpg", "2026\\a.jpg", "2026/")) {
            assertThatThrownBy(() -> store.objectKey(key)).as(key).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(store.objectKey("2026/12/08/a.jpg")).isEqualTo(prefix + "2026/12/08/a.jpg");
    }

    @Test
    void theStartStopsOnABucketThatIsNotThere() {
        try (S3BlobStore missing = new S3BlobStore(SeaweedFsTestStore.client(), "no-such-bucket-" + UUID.randomUUID(), "")) {
            assertThatThrownBy(missing::requireBucket)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("does not exist");
            assertThat(missing.reachable()).isFalse();
        }
        store.requireBucket();
    }

    @Test
    void theStartStopsOnAKeyTheStoreRefuses() {
        S3Client wrongSecret = SeaweedFsTestStore.client(SeaweedFsTestStore.endpoint(),
                SeaweedFsTestStore.ACCESS_KEY, "not-the-secret");
        try (S3BlobStore refused = new S3BlobStore(wrongSecret, SeaweedFsTestStore.BUCKET, "")) {
            assertThatThrownBy(refused::requireBucket)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("refused the access key");
        }
    }

    /**
     * A store that does not answer is an error, never «the file is missing»: the missing-file count
     * would otherwise report every row the moment the bucket is down.
     */
    @Test
    void aStoreThatDoesNotAnswerIsAnErrorNotAMissingFile() {
        StorageProperties.S3 settings = new StorageProperties.S3();
        settings.setEndpoint("http://127.0.0.1:1");
        settings.setBucket("unreachable");
        settings.setAccessKey("a");
        settings.setSecretKey("b");
        settings.setConnectTimeout(Duration.ofMillis(500));
        try (S3BlobStore down = new S3BlobStore(BlobStoreConfig.newS3Client(settings), "unreachable", "")) {
            // Unavailable, not merely failed: the API answers it with 503 STORAGE_UNAVAILABLE.
            assertThatThrownBy(() -> down.exists("2026/12/08/a.jpg")).isInstanceOf(StorageUnavailableException.class);
            assertThatThrownBy(() -> down.put("2026/12/08/a.jpg", new byte[] {1}, "image/jpeg"))
                    .isInstanceOf(StorageUnavailableException.class);
            assertThatThrownBy(() -> down.open("2026/12/08/a.jpg")).isInstanceOf(StorageUnavailableException.class);
            assertThatThrownBy(() -> down.forEach(blob -> true)).isInstanceOf(StorageUnavailableException.class);
            assertThat(down.reachable()).isFalse();
            assertThatThrownBy(down::requireBucket)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("cannot be reached");
        }
    }
}
