package com.hnp.backendofflinefirst.storage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** The contract on the filesystem store — the default, and the behaviour before S3 existed. */
class FilesystemBlobStoreContractTest extends BlobStoreContractTest {

    @TempDir
    Path tmp;

    private FilesystemBlobStore store;

    @BeforeEach
    void setUp() {
        store = new FilesystemBlobStore(tmp.resolve("attachments"));
    }

    @Override
    protected BlobStore store() {
        return store;
    }

    @Test
    void aKeyIsAPathUnderTheRootAndAnEmptiedShardIsPruned() throws Exception {
        store.put("2026/12/08/a.jpg", new byte[] {1, 2, 3}, "image/jpeg");
        assertThat(store.root().resolve("2026/12/08/a.jpg")).hasBinaryContent(new byte[] {1, 2, 3});

        store.delete("2026/12/08/a.jpg");

        assertThat(store.pruneEmptyDirectories()).isEqualTo(3);
        assertThat(Files.list(store.root())).isEmpty();
    }

    @Test
    void aRootThatDoesNotExistYetListsNothingAndIsCreatedByTheFirstPut() throws Exception {
        store.forEach(blob -> {
            throw new AssertionError("nothing to list");
        });

        store.put("2026/12/08/b.png", new byte[] {9}, "image/png");

        assertThat(store.exists("2026/12/08/b.png")).isTrue();
    }
}
