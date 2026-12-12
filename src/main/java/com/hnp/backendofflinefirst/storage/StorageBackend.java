package com.hnp.backendofflinefirst.storage;

import software.amazon.awssdk.services.s3.S3Client;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The one backend every namespace's {@link BlobStore} is built from: the filesystem, or one
 * S3-compatible bucket reached through one client (roadmap §63).
 *
 * <p>Built once from {@code app.storage.*}. An unknown type, or an {@code s3} type missing a setting
 * or pointing at a bucket that is not there, stops the start rather than leaving the application
 * without a store. In {@code s3} mode the bucket is checked once, and the namespaces share the
 * client and its connection pool; this backend closes it once, at shutdown.
 *
 * <p><b>Namespaces never overlap.</b> In a bucket each one is its own folder under the prefix. On
 * the filesystem each keeps the directory its owner always used, and a directory inside another
 * namespace's directory stops the start: the attachment orphan sweep deletes every file no
 * attachment row names, so a reference-documents directory configured under the attachments
 * directory would lose every manual at the next sweep.
 */
public final class StorageBackend implements AutoCloseable {

    /** {@code filesystem} or {@code s3}, lower case. */
    private final String type;
    private final S3Client s3;
    private final String bucket;
    private final String prefix;
    private final List<Namespace> namespaces = new ArrayList<>();

    private record Namespace(String folder, Path root) {
    }

    private StorageBackend(String type, S3Client s3, String bucket, String prefix) {
        this.type = type;
        this.s3 = s3;
        this.bucket = bucket;
        this.prefix = prefix;
    }

    /** The backend {@code app.storage.*} describes, checked now. */
    public static StorageBackend from(StorageProperties properties) {
        String type = properties.getType() == null ? "" : properties.getType().trim().toLowerCase(Locale.ROOT);
        return switch (type) {
            case "filesystem" -> new StorageBackend(type, null, null, null);
            case "s3" -> s3(properties.getS3());
            default -> throw new IllegalStateException("app.storage.type must be filesystem or s3; it is '"
                    + properties.getType() + "'");
        };
    }

    private static StorageBackend s3(StorageProperties.S3 settings) {
        if (!settings.missing().isEmpty()) {
            throw new IllegalStateException("app.storage.type is s3, and these are not set: "
                    + String.join(", ", settings.missing()));
        }
        S3Client client = BlobStoreConfig.newS3Client(settings);
        String prefix = S3BlobStore.normalisePrefix(settings.getPrefix());
        try {
            // One check for every namespace: they are folders of the same bucket.
            new S3BlobStore(client, settings.getBucket(), prefix, false).requireBucket();
        } catch (RuntimeException e) {
            client.close();
            throw e;
        }
        return new StorageBackend("s3", client, settings.getBucket().trim(), prefix);
    }

    /** Whether the bytes go to a bucket. */
    public boolean isS3() {
        return "s3".equals(type);
    }

    /**
     * The store of one namespace.
     *
     * @param folder         its folder in a bucket, ending in {@code /}: {@code attachments/}
     * @param filesystemRoot its directory on the filesystem, the one the owner always used
     */
    public synchronized BlobStore namespace(String folder, Path filesystemRoot) {
        if (folder == null || !folder.endsWith("/") || folder.startsWith("/") || folder.contains("..")) {
            throw new IllegalArgumentException("A namespace folder is relative and ends in '/': " + folder);
        }
        Path root = filesystemRoot.toAbsolutePath().normalize();
        for (Namespace existing : namespaces) {
            if (existing.folder().equals(folder)) {
                throw new IllegalStateException("The storage namespace " + folder + " is configured twice.");
            }
            if (!isS3() && (root.startsWith(existing.root()) || existing.root().startsWith(root))) {
                throw new IllegalStateException("The " + folder + " directory " + root + " and the "
                        + existing.folder() + " directory " + existing.root()
                        + " overlap. Each kind of file needs a directory of its own, or one sweep would delete"
                        + " the other's files (docs/deployment.md).");
            }
        }
        namespaces.add(new Namespace(folder, root));
        if (isS3()) {
            return new S3BlobStore(s3, bucket, prefix + folder, false);
        }
        return new FilesystemBlobStore(root);
    }

    @Override
    public void close() {
        if (s3 != null) {
            s3.close();
        }
    }
}
