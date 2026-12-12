package com.hnp.backendofflinefirst.storage;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code app.storage.*}: which backend holds the application's files (attachments, reference
 * documents, imports), and how to reach an S3 one.
 * On the filesystem each namespace keeps its own directory setting, as it always did.
 */
@Component
@ConfigurationProperties(prefix = "app.storage")
@Getter
@Setter
public class StorageProperties {

    /** {@code filesystem} (default) or {@code s3}. */
    private String type = "filesystem";

    private S3 s3 = new S3();

    @Getter
    @Setter
    public static class S3 {

        /** {@code https://minio.plant.local:9000}; blank for AWS itself. */
        private String endpoint = "";

        private String region = "us-east-1";

        private String bucket = "";

        /** Every object of this installation is under it; the attachments under {@code <prefix>attachments/}. */
        private String prefix = "logsheet/";

        /** {@code true} for nearly every on-premises store: the bucket in the path, not the host name. */
        private boolean pathStyle = true;

        private String accessKey = "";

        private String secretKey = "";

        /** To open a connection. */
        private Duration connectTimeout = Duration.ofSeconds(5);

        /** Of silence on an open connection — the one limit a transfer has, whatever its size. */
        private Duration readTimeout = Duration.ofSeconds(30);

        /**
         * Connections to the store. A download holds one until its last byte, so this is how many
         * photos and videos can be streamed at once.
         */
        private int maxConnections = 32;

        /** The settings an S3 store cannot start without, by property name. */
        public List<String> missing() {
            List<String> missing = new ArrayList<>();
            if (bucket == null || bucket.isBlank()) {
                missing.add("app.storage.s3.bucket");
            }
            if (accessKey == null || accessKey.isBlank()) {
                missing.add("app.storage.s3.access-key");
            }
            if (secretKey == null || secretKey.isBlank()) {
                missing.add("app.storage.s3.secret-key");
            }
            if (region == null || region.isBlank()) {
                missing.add("app.storage.s3.region");
            }
            return missing;
        }
    }
}
