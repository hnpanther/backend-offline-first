package com.hnp.backendofflinefirst.service.importjob;

import com.hnp.backendofflinefirst.config.ImportStorageProperties;
import com.hnp.backendofflinefirst.storage.FilesystemBlobStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The imports namespace on the filesystem: a job's file under the key its row records, a row
 * written before 2026-12-12 (an absolute path) still found, and the lookup previews' folder
 * listed without the jobs beside it.
 */
class ImportFileStorageServiceTest {

    @TempDir Path root;

    private ImportFileStorageService service;

    @BeforeEach
    void setUp() {
        ImportStorageProperties properties = new ImportStorageProperties();
        properties.setStoragePath(root.toString());
        service = new ImportFileStorageService(properties, new FilesystemBlobStore(root));
    }

    @Test
    void aStagedUploadIsStoredWhereTheJobsAlwaysWereAndFetchedBack() throws Exception {
        Path staged = service.stage(new MockMultipartFile("file", "x.xlsx", ImportFileStorageService.XLSX, new byte[] {1, 2, 3}));
        try {
            String key = service.store("uuid-1", "Assets (v2).xlsx", staged);

            assertThat(key).isEqualTo("uuid-1-Assets__v2_.xlsx");
            assertThat(Files.readAllBytes(root.resolve(key))).containsExactly(1, 2, 3);
            Path fetched = service.fetch(key);
            assertThat(Files.readAllBytes(fetched)).containsExactly(1, 2, 3);
            service.deleteTemporary(fetched);
            assertThat(fetched).doesNotExist();
        } finally {
            service.deleteTemporary(staged);
        }
    }

    @Test
    void aRowWrittenBeforeTheChangeHoldsAnAbsolutePathAndIsStillFound() throws Exception {
        Files.write(root.resolve("old-job-assets.xlsx"), new byte[] {9});
        String legacy = root.resolve("old-job-assets.xlsx").toAbsolutePath().toString();

        assertThat(service.keyOf(legacy)).isEqualTo("old-job-assets.xlsx");
        assertThat(service.exists(legacy)).isTrue();
        assertThat(Files.readAllBytes(service.fetch(legacy))).containsExactly(9);

        service.deleteQuietly(legacy);
        assertThat(root.resolve("old-job-assets.xlsx")).doesNotExist();
    }

    @Test
    void anAbsolutePathOutsideTheImportDirectoryNamesNothing() {
        String outside = root.getParent().resolve("elsewhere.xlsx").toAbsolutePath().toString();

        assertThat(service.keyOf(outside)).isNull();
        assertThatThrownBy(() -> service.fetch(outside)).isInstanceOf(NoSuchFileException.class);
        assertThatThrownBy(() -> service.fetch("../elsewhere.xlsx")).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.keyOf(null)).isNull();
        assertThat(service.keyOf(" ")).isNull();
    }

    @Test
    void theLookupPreviewFolderIsListedWithoutTheJobsBesideIt() throws Exception {
        Files.write(root.resolve("job-1-a.xlsx"), new byte[] {1});
        service.putBytes("lookup-previews/7-token.name", "personnel.xlsx".getBytes(), "text/plain");

        List<String> listed = new ArrayList<>();
        service.forEachUnder("lookup-previews/", blob -> listed.add(blob.key()));

        assertThat(listed).containsExactly("lookup-previews/7-token.name");
        assertThat(new String(service.readAll("lookup-previews/7-token.name"))).isEqualTo("personnel.xlsx");
        assertThatThrownBy(() -> service.readAll("lookup-previews/none.xlsx")).isInstanceOf(NoSuchFileException.class);
    }
}
