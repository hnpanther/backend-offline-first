package com.hnp.backendofflinefirst.storage;

import lombok.extern.slf4j.Slf4j;
import com.hnp.backendofflinefirst.config.ImportStorageProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

import java.net.URI;
import java.nio.file.Path;

/**
 * The stores the application's file bytes go to, one per namespace, all from the one backend
 * {@code app.storage.type} chooses (roadmap §63):
 *
 * <pre>
 *   namespace             filesystem (default)                    s3
 *   attachments/          app.attachments.storage-dir             &lt;prefix&gt;attachments/
 *   reference-documents/  app.reference-documents.storage-dir     &lt;prefix&gt;reference-documents/
 *   imports/              app.import.storage-path                 &lt;prefix&gt;imports/
 * </pre>
 *
 * <p>On the filesystem each namespace keeps the directory it always had, so an upgrade moves no
 * file. Any other type stops the start, rather than leaving the application without a store.
 *
 * <p><b>Switching an installation that already has files is a copy, not a setting.</b> The rows
 * keep their keys, so the bucket must hold an object at every one of them first — otherwise every
 * old photo and manual answers «missing». The start in {@code s3} mode refuses a bucket that is not
 * there or credentials the store refuses; it cannot know whether the copy was made. The settings
 * page's count of rows whose file is missing is the check after switching (deployment.md).
 */
@Slf4j
@Configuration
public class BlobStoreConfig {

    /** Attachments under their own folder of the installation's prefix. */
    static final String ATTACHMENTS_FOLDER = "attachments/";
    /** Reference documents (V60): PDF manuals and pictures. */
    static final String REFERENCE_DOCUMENTS_FOLDER = "reference-documents/";
    /** Master-data and lookup-list Excel uploads while their job or preview lasts. */
    static final String IMPORTS_FOLDER = "imports/";

    /** The backend every namespace shares; closed once at shutdown, which closes the S3 client. */
    @Bean(destroyMethod = "close")
    public StorageBackend storageBackend(StorageProperties properties) {
        return StorageBackend.from(properties);
    }

    /** The attachment store; the one an unqualified {@code BlobStore} means. */
    @Bean
    @Primary
    public BlobStore attachmentBlobStore(StorageBackend storageBackend,
                                         @Value("${app.attachments.storage-dir}") String storageDir) {
        return named("Attachment files", storageBackend.namespace(ATTACHMENTS_FOLDER, Path.of(storageDir)));
    }

    @Bean
    public BlobStore referenceDocumentBlobStore(StorageBackend storageBackend,
                                                @Value("${app.reference-documents.storage-dir}") String storageDir) {
        return named("Reference documents", storageBackend.namespace(REFERENCE_DOCUMENTS_FOLDER, Path.of(storageDir)));
    }

    @Bean
    public BlobStore importBlobStore(StorageBackend storageBackend, ImportStorageProperties importProperties) {
        return named("Import files", storageBackend.namespace(IMPORTS_FOLDER, Path.of(importProperties.getStoragePath())));
    }

    /** Each namespace's readiness: the bucket answering a {@code HeadBucket}; always up on the filesystem. */
    @Bean
    public HealthIndicator attachmentStorageHealthIndicator(@Qualifier("attachmentBlobStore") BlobStore store) {
        return health(store);
    }

    @Bean
    public HealthIndicator referenceDocumentStorageHealthIndicator(@Qualifier("referenceDocumentBlobStore") BlobStore store) {
        return health(store);
    }

    @Bean
    public HealthIndicator importStorageHealthIndicator(@Qualifier("importBlobStore") BlobStore store) {
        return health(store);
    }

    static HealthIndicator health(BlobStore store) {
        return () -> store.reachable() ? Health.up().build() : Health.down().build();
    }

    private static BlobStore named(String what, BlobStore store) {
        log.info("{} are stored in {}", what, store.describe());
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
