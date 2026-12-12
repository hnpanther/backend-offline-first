package com.hnp.backendofflinefirst.service.importjob;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Adapts a file on local disk — the request temporary an import job reads — for reuse of the
 * existing MultipartFile-based import methods. The name is the one the administrator uploaded,
 * so an error report names their file rather than the temporary.
 */
public final class PathMultipartFile implements MultipartFile {

    private final Path path;
    private final String originalFilename;

    public PathMultipartFile(Path path) {
        this(path, null);
    }

    public PathMultipartFile(Path path, String originalFilename) {
        this.path = path;
        this.originalFilename = originalFilename;
    }

    @Override
    public String getName() {
        return "file";
    }

    @Override
    public String getOriginalFilename() {
        return originalFilename != null && !originalFilename.isBlank()
                ? originalFilename : path.getFileName().toString();
    }

    @Override
    public String getContentType() {
        return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public long getSize() {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0L;
        }
    }

    @Override
    public byte[] getBytes() throws IOException {
        return Files.readAllBytes(path);
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return Files.newInputStream(path);
    }

    @Override
    public void transferTo(java.io.File dest) throws IOException, IllegalStateException {
        Files.copy(path, dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
