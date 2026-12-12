package com.hnp.backendofflinefirst.storage;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What every {@link BlobStore} must do, run against the filesystem and against SeaweedFS: the
 * application changes stores by one setting, so the two must not differ in anything it relies on.
 */
abstract class BlobStoreContractTest {

    /** A store over a root or a prefix no other test uses. */
    protected abstract BlobStore store();

    private static String key(String extension) {
        return "2026/12/08/" + UUID.randomUUID() + extension;
    }

    private static byte[] bytes(int size, long seed) {
        byte[] content = new byte[size];
        new Random(seed).nextBytes(content);
        return content;
    }

    private static byte[] readAll(Resource resource) throws Exception {
        try (InputStream in = resource.getInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test
    void whatIsPutIsReadBackWithItsLength() throws Exception {
        BlobStore store = store();
        String key = key(".jpg");
        byte[] content = bytes(70_000, 1);

        store.put(key, content, "image/jpeg");

        assertThat(store.exists(key)).isTrue();
        Resource resource = store.open(key);
        assertThat(resource.contentLength()).isEqualTo(content.length);
        assertThat(resource.getFilename()).isEqualTo(key.substring(key.lastIndexOf('/') + 1));
        assertThat(readAll(resource)).isEqualTo(content);
        // A second stream from the same resource reads it again from the start.
        assertThat(readAll(resource)).isEqualTo(content);
    }

    @Test
    void aSecondPutAtTheSameKeyReplacesTheFirst() throws Exception {
        BlobStore store = store();
        String key = key(".png");
        store.put(key, bytes(1000, 2), "image/png");
        byte[] second = bytes(500, 3);

        store.put(key, second, "image/png");

        assertThat(readAll(store.open(key))).isEqualTo(second);
    }

    @Test
    void aKeyNothingWasPutAtDoesNotExist() throws Exception {
        assertThat(store().exists(key(".jpg"))).isFalse();
    }

    /** The missing-file count asks a page of keys at once; it must answer exactly as one by one. */
    @Test
    void existingAnswersAPageOfKeysAcrossFoldersAsSingleLookupsWould() throws Exception {
        BlobStore store = store();
        String day = UUID.randomUUID().toString().substring(0, 8);
        String a = "2026/12/" + day + "/a.jpg";
        String b = "2026/12/" + day + "/b.jpg";
        String c = "2026/11/" + day + "/c.jpg";
        for (String key : List.of(a, b, c)) {
            store.put(key, bytes(20, 7), "image/jpeg");
        }
        String missingSameFolder = "2026/12/" + day + "/gone.jpg";
        String missingOtherFolder = "2026/10/" + day + "/gone.jpg";

        assertThat(store.existing(List.of(a, b, c, missingSameFolder, missingOtherFolder, "../escape.jpg")))
                .containsExactlyInAnyOrder(a, b, c);
        assertThat(store.existing(List.of())).isEmpty();
    }

    @Test
    void deleteRemovesAndDeletingNothingIsNotAnError() throws Exception {
        BlobStore store = store();
        String key = key(".webp");
        store.put(key, bytes(100, 4), "image/webp");

        store.delete(key);
        store.delete(key);

        assertThat(store.exists(key)).isFalse();
    }

    /** What Spring does to answer {@code Range: bytes=start-end}: skip, then read the range. */
    @Test
    void aStreamSkippedBeforeItsFirstReadStartsThere() throws Exception {
        BlobStore store = store();
        String key = key(".mp4");
        byte[] content = bytes(200_000, 5);
        store.put(key, content, "video/mp4");

        try (InputStream in = store.open(key).getInputStream()) {
            assertThat(in.skip(150_000)).isEqualTo(150_000);
            byte[] range = in.readNBytes(1000);
            assertThat(range).isEqualTo(Arrays.copyOfRange(content, 150_000, 151_000));
        }
        try (InputStream in = store.open(key).getInputStream()) {
            byte[] head = in.readNBytes(10);
            assertThat(in.skip(90)).isEqualTo(90);
            assertThat(in.readNBytes(10)).isEqualTo(Arrays.copyOfRange(content, 100, 110));
            assertThat(head).isEqualTo(Arrays.copyOfRange(content, 0, 10));
        }
        try (InputStream in = store.open(key).getInputStream()) {
            assertThat(in.skip(content.length)).isEqualTo(content.length);
            assertThat(in.read()).isEqualTo(-1);
        }
    }

    @Test
    void theListingNamesEachObjectByItsKeyWithItsSizeAndTime() throws Exception {
        BlobStore store = store();
        long before = System.currentTimeMillis() - 60_000;
        Map<String, Integer> written = new TreeMap<>();
        for (int i = 0; i < 5; i++) {
            String key = key(".ogg");
            written.put(key, 10 + i);
            store.put(key, bytes(10 + i, i), "audio/ogg");
        }

        Map<String, Long> listed = new TreeMap<>();
        store.forEach(blob -> {
            listed.put(blob.key(), blob.sizeBytes());
            assertThat(blob.lastModifiedMs()).isGreaterThan(before);
            return true;
        });

        assertThat(listed.keySet()).containsAll(written.keySet());
        written.forEach((key, size) -> assertThat(listed.get(key)).isEqualTo(size.longValue()));
    }

    @Test
    void theListingStopsWhenTheConsumerSaysSo() throws Exception {
        BlobStore store = store();
        for (int i = 0; i < 3; i++) {
            store.put(key(".mp3"), "ID3 abcdefghijk".getBytes(StandardCharsets.US_ASCII), "audio/mpeg");
        }
        List<String> seen = new ArrayList<>();

        store.forEach(blob -> {
            seen.add(blob.key());
            return false;
        });

        assertThat(seen).hasSize(1);
    }

    @Test
    void aKeyThatWouldLeaveTheRootIsRefused() {
        BlobStore store = store();
        for (String key : List.of("../escape.jpg", "2026/../../escape.jpg")) {
            assertThatThrownBy(() -> store.put(key, bytes(10, 6), "image/jpeg"))
                    .as(key).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> store.exists(key)).as(key).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> store.delete(key)).as(key).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> store.exists(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aFileIsPutWithoutBeingReadIntoMemoryAndTheSourceIsLeftAlone() throws Exception {
        BlobStore store = store();
        String key = key(".pdf");
        byte[] content = bytes(3 * 1024 * 1024 + 17, 7);
        Path source = Files.createTempFile("contract-", ".part");
        try {
            Files.write(source, content);

            store.putFile(key, source, "application/pdf");

            assertThat(readAll(store.open(key))).isEqualTo(content);
            assertThat(store.open(key).contentLength()).isEqualTo(content.length);
            assertThat(Files.readAllBytes(source)).as("the caller owns the source").isEqualTo(content);
            store.putFile(key, writeTemp(bytes(10, 8)), "application/pdf");
            assertThat(store.open(key).contentLength()).as("a second put replaces").isEqualTo(10);
        } finally {
            Files.deleteIfExists(source);
        }
    }

    @Test
    void aFolderListingSeesOnlyThatFolder() throws Exception {
        BlobStore store = store();
        String inside = "lookup-previews/" + UUID.randomUUID() + ".xlsx";
        String beside = UUID.randomUUID() + "-import.xlsx";
        String lookalike = "lookup-previews-old/" + UUID.randomUUID() + ".xlsx";
        store.put(inside, bytes(5, 9), "application/octet-stream");
        store.put(beside, bytes(5, 10), "application/octet-stream");
        store.put(lookalike, bytes(5, 11), "application/octet-stream");

        List<String> listed = new ArrayList<>();
        store.forEachUnder("lookup-previews/", blob -> listed.add(blob.key()));
        List<String> nothing = new ArrayList<>();
        store.forEachUnder("never-written/", blob -> nothing.add(blob.key()));

        assertThat(listed).containsExactly(inside);
        assertThat(nothing).isEmpty();
        assertThatThrownBy(() -> store.forEachUnder("../", blob -> true)).isInstanceOf(IllegalArgumentException.class);
    }

    private static Path writeTemp(byte[] content) throws Exception {
        Path temp = Files.createTempFile("contract-", ".part");
        temp.toFile().deleteOnExit();
        return Files.write(temp, content);
    }

    @Test
    void theStoreAnswersItsReadinessCheck() {
        assertThat(store().reachable()).isTrue();
        assertThat(store().describe()).isNotBlank();
    }
}
