package com.hnp.backendofflinefirst.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;

/**
 * The one {@link BlobStore} attachment bytes go to, chosen by {@code app.storage.type}:
 *
 * <pre>
 *   filesystem   under app.attachments.storage-dir — the default; no S3 setting, no network
 *   s3           an S3-compatible bucket, app.storage.s3.*, objects under &lt;prefix&gt;attachments/
 * </pre>
 *
 * <p>Any other value stops the start, rather than leaving the application without a store.
 *
 * <p><b>Switching an installation that already has files is a copy, not a setting.</b> The rows
 * keep their keys, so the bucket must hold an object at every one of them first — otherwise every
 * old photo answers «missing». The start in {@code s3} mode refuses a bucket that is not there or
 * credentials the store refuses; it cannot know whether the copy was made. The settings page's
 * count of rows whose file is missing is the check after switching (deployment.md).
 */
@Slf4j
@Configuration
public class BlobStoreConfig {

    /** Attachments under their own folder of the installation's prefix, so other owners can follow. */
    static final String ATTACHMENTS_FOLDER = "attachments/";

    @Bean
    public BlobStore attachmentBlobStore(StorageProperties properties,
                                         @Value("${app.attachments.storage-dir}") String storageDir) {
        String type = properties.getType() == null ? "" : properties.getType().trim().toLowerCase(Locale.ROOT);
        BlobStore store = switch (type) {
            case "filesystem" -> new FilesystemBlobStore(Path.of(storageDir));
            case "s3" -> s3Store(properties.getS3());
            default -> throw new IllegalStateException("app.storage.type must be filesystem or s3; it is '"
                    + properties.getType() + "'");
        };
        log.info("Attachment files are stored in {}", store.describe());
        return store;
    }

    /** The store's readiness: the bucket answering a {@code HeadBucket}; always up on the filesystem. */
    @Bean
    public HealthIndicator attachmentStorageHealthIndicator(BlobStore attachmentBlobStore) {
        return () -> attachmentBlobStore.reachable() ? Health.up().build() : Health.down().build();
    }

    static S3BlobStore s3Store(StorageProperties.S3 settings) {
        if (!settings.missing().isEmpty()) {
            throw new IllegalStateException("app.storage.type is s3, and these are not set: "
                    + String.join(", ", settings.missing()));
        }
        S3BlobStore store = new S3BlobStore(newS3Client(settings), settings.getBucket(),
                S3BlobStore.normalisePrefix(settings.getPrefix()) + ATTACHMENTS_FOLDER);
        try {
            store.requireBucket();
        } catch (RuntimeException e) {
            store.close();
            throw e;
        }
        return store;
    }

    /** The client for these settings: path-style by default, the synchronous Apache 5 transport. */
    static S3Client newS3Client(StorageProperties.S3 settings) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(settings.getRegion().trim()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(settings.getAccessKey(), settings.getSecretKey())))
                .forcePathStyle(settings.isPathStyle())
                .httpClientBuilder(Apache5HttpClient.builder()
                        .maxConnections(settings.getMaxConnections())
                        .connectionTimeout(settings.getConnectTimeout())
                        .socketTimeout(settings.getReadTimeout()));
        if (settings.getEndpoint() != null && !settings.getEndpoint().isBlank()) {
            builder.endpointOverride(URI.create(settings.getEndpoint().trim()));
        }
        return builder.build();
    }
}
