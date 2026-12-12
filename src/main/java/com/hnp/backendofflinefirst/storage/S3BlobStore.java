package com.hnp.backendofflinefirst.storage;

import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration;
import org.springframework.core.io.Resource;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * One namespace's bytes in one bucket of an S3-compatible store — SeaweedFS, MinIO, Ceph RGW,
 * file-management's {@code /s3} or S3 itself — through the AWS SDK and nothing product-specific.
 *
 * <p><b>Every object at its row's key, under one prefix.</b> The object key is
 * {@code <prefix><storage_key>}, so a tree copied from the filesystem lands where its rows already
 * point, and two installations (or two owners of bytes) can share a bucket without seeing each
 * other's objects. The sweep lists only this prefix.
 *
 * <p><b>One request per write.</b> An attachment is at most a few tens of megabytes and arrives
 * whole ({@code app.attachments.max-file-size-bytes}), so a single {@code PutObject} with its
 * length is enough; there is no multipart upload to abort.
 *
 * <p><b>A failure is never "missing".</b> Only a 404 answers {@code exists == false}; anything else
 * the store answers, or a store that does not answer, is an {@link IOException}. The orphan sweep
 * deletes by listing, never by a failed lookup, and the missing-file count must not report every
 * row the moment the store is down.
 *
 * <p><b>A store that hangs costs seconds, not minutes.</b> Every call that moves no body — a
 * {@code HeadObject}, which comes before every download, a listing, a delete, and the wait for a
 * download's first byte — is limited to {@link #ATTEMPT_TIMEOUT} an attempt and
 * {@link #CALL_TIMEOUT} with its retries. Without them, a store that accepted connections and
 * never answered held a download for 120 s (30 s of silence, times the SDK's retries), measured
 * with SeaweedFS paused. An upload is limited only by {@code app.storage.s3.read-timeout} of
 * silence, since its length is the file's.
 */
@Slf4j
public class S3BlobStore implements BlobStore, AutoCloseable {

    /** One attempt of a call that moves no body, and the wait for a download's response headers. */
    static final Duration ATTEMPT_TIMEOUT = Duration.ofSeconds(5);

    /** Such a call in all, retries included. */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(15);

    /** Applied to every request that moves no body. */
    static final Consumer<AwsRequestOverrideConfiguration.Builder> QUICK =
            override -> override.apiCallAttemptTimeout(ATTEMPT_TIMEOUT).apiCallTimeout(CALL_TIMEOUT);

    /** The readiness check: one short attempt, so a store that hangs cannot hang the probe. */
    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(3);

    private final S3Client s3;
    private final String bucket;
    private final String prefix;
    /** Whether {@link #close} closes the client: false when the namespaces share one (BlobStoreConfig). */
    private final boolean ownsClient;

    /**
     * @param prefix put every key under this; blank for none. A trailing {@code /} is added when
     *               missing and a leading one removed, so {@code logsheet}, {@code /logsheet} and
     *               {@code logsheet/} are one prefix.
     */
    public S3BlobStore(S3Client s3, String bucket, String prefix) {
        this(s3, bucket, prefix, true);
    }

    /**
     * @param ownsClient {@code false} when several namespaces share the client and whoever built it
     *                   closes it once
     */
    public S3BlobStore(S3Client s3, String bucket, String prefix, boolean ownsClient) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("An S3 store needs a bucket.");
        }
        this.s3 = s3;
        this.bucket = bucket.trim();
        this.prefix = normalisePrefix(prefix);
        this.ownsClient = ownsClient;
    }

    static String normalisePrefix(String prefix) {
        if (prefix == null) {
            return "";
        }
        String p = prefix.trim();
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        if (p.isEmpty()) {
            return "";
        }
        return p.endsWith("/") ? p : p + "/";
    }

    /** The prefix every object key starts with; empty for none. */
    public String prefix() {
        return prefix;
    }

    public String bucket() {
        return bucket;
    }

    /**
     * Refuses to start against a bucket that is not there, or with credentials the store does not
     * accept: a start that stops and says why is better than a first photo that cannot be saved.
     */
    public void requireBucket() {
        try {
            s3.headBucket(request -> request.bucket(bucket).overrideConfiguration(QUICK));
        } catch (S3Exception e) {
            String reason = switch (e.statusCode()) {
                case 404 -> "the bucket " + bucket + " does not exist; create it first (deployment.md, «Files in an S3 bucket»)";
                case 301, 400 -> "the store refused the bucket " + bucket + " (" + e.statusCode()
                        + "); check app.storage.s3.region and app.storage.s3.path-style";
                case 401, 403 -> "the store refused the access key for the bucket " + bucket
                        + "; check APP_STORAGE_S3_ACCESS_KEY and APP_STORAGE_S3_SECRET_KEY";
                default -> "the store answered " + e.statusCode() + " for the bucket " + bucket;
            };
            throw new IllegalStateException("S3 file storage: " + reason, e);
        } catch (SdkClientException e) {
            throw new IllegalStateException("S3 file storage cannot be reached: " + e.getMessage(), e);
        }
    }

    @Override
    public void put(String key, byte[] content, String contentType) throws IOException {
        String objectKey = objectKey(key);
        try {
            s3.putObject(request -> request.bucket(bucket).key(objectKey)
                            .contentType(contentType == null ? "application/octet-stream" : contentType)
                            .contentLength((long) content.length),
                    RequestBody.fromBytes(content));
        } catch (SdkException e) {
            throw failure("write", objectKey, e);
        }
    }

    /**
     * One sized {@code PutObject} read from the file: the SDK streams it and can replay it for a
     * retry, so a 50 MB manual never sits in the heap.
     */
    @Override
    public void putFile(String key, Path source, String contentType) throws IOException {
        String objectKey = objectKey(key);
        long length = Files.size(source);
        try {
            s3.putObject(request -> request.bucket(bucket).key(objectKey)
                            .contentType(contentType == null ? "application/octet-stream" : contentType)
                            .contentLength(length),
                    RequestBody.fromFile(source));
        } catch (SdkException e) {
            throw failure("write", objectKey, e);
        }
    }

    /**
     * A {@code HeadObject} for the length and time Spring needs, and a stream that opens the object
     * only when it is first read — from where a {@code Range} request skipped to.
     */
    @Override
    public Resource open(String key) throws IOException {
        String objectKey = objectKey(key);
        HeadObjectResponse head = head(objectKey);
        if (head == null) {
            throw new NoSuchFileException(objectKey);
        }
        long lastModified = head.lastModified() == null ? 0L : head.lastModified().toEpochMilli();
        return new S3ObjectResource(s3, bucket, objectKey, head.contentLength(), lastModified);
    }

    @Override
    public boolean exists(String key) throws IOException {
        return head(objectKey(key)) != null;
    }

    /**
     * One {@code ListObjectsV2} per folder the keys are in, never a {@code HeadObject} per key.
     * Keys start with their upload day and the caller pages rows in key order, so a page of five
     * hundred rows is one or two day folders: measured on SeaweedFS, 279 rows went from about
     * 1.5 s of {@code HEAD}s to a handful of listings (performance.md §4l).
     */
    @Override
    public Set<String> existing(Collection<String> keys) throws IOException {
        Map<String, List<String>> byFolder = new HashMap<>();
        for (String key : keys) {
            String objectKey;
            try {
                objectKey = objectKey(key);
            } catch (IllegalArgumentException e) {
                continue;
            }
            String folder = objectKey.substring(0, objectKey.lastIndexOf('/') + 1);
            byFolder.computeIfAbsent(folder, f -> new ArrayList<>()).add(key);
        }
        Set<String> present = new HashSet<>();
        for (Map.Entry<String, List<String>> folder : byFolder.entrySet()) {
            Set<String> listed = new HashSet<>();
            try {
                for (S3Object object : s3.listObjectsV2Paginator(request -> request.bucket(bucket)
                        .prefix(folder.getKey()).delimiter("/").overrideConfiguration(QUICK)).contents()) {
                    listed.add(object.key());
                }
            } catch (SdkException e) {
                throw failure("list", folder.getKey(), e);
            }
            for (String key : folder.getValue()) {
                if (listed.contains(prefix + key)) {
                    present.add(key);
                }
            }
        }
        return present;
    }

    @Override
    public void delete(String key) throws IOException {
        String objectKey = objectKey(key);
        try {
            s3.deleteObject(request -> request.bucket(bucket).key(objectKey).overrideConfiguration(QUICK));
        } catch (SdkException e) {
            throw failure("delete", objectKey, e);
        }
    }

    /** {@code ListObjectsV2} under the prefix and the folder, a page of up to 1000 at a time. */
    @Override
    public void forEachUnder(String folder, Predicate<StoredBlob> consumer) throws IOException {
        String listed = folder == null || folder.isBlank() ? prefix : objectKey(folderKey(folder)) + "/";
        try {
            for (S3Object object : s3.listObjectsV2Paginator(request -> request.bucket(bucket).prefix(listed)
                            .overrideConfiguration(QUICK))
                    .contents()) {
                if (object.key().endsWith("/")) {
                    // A folder marker some stores list; it holds no bytes and no row names it.
                    continue;
                }
                long lastModified = object.lastModified() == null ? 0L : object.lastModified().toEpochMilli();
                StoredBlob blob = new StoredBlob(object.key().substring(prefix.length()),
                        object.size() == null ? 0L : object.size(), lastModified);
                if (!consumer.test(blob)) {
                    return;
                }
            }
        } catch (SdkException e) {
            throw failure("list", listed, e);
        }
    }

    /** A folder checked as a key would be: relative, no {@code ..}, no empty segment, ending in {@code /}. */
    private static String folderKey(String folder) {
        String f = folder.endsWith("/") ? folder.substring(0, folder.length() - 1) : folder;
        if (f.isEmpty()) {
            throw new IllegalArgumentException("Storage folder is required.");
        }
        return f;
    }

    @Override
    public boolean reachable() {
        try {
            s3.headBucket(request -> request.bucket(bucket)
                    .overrideConfiguration(o -> o.apiCallTimeout(HEALTH_TIMEOUT).apiCallAttemptTimeout(HEALTH_TIMEOUT)));
            return true;
        } catch (SdkException e) {
            log.warn("S3 storage bucket {} does not answer: {}", bucket, e.getMessage());
            return false;
        }
    }

    @Override
    public String describe() {
        return "the S3 bucket " + bucket + (prefix.isEmpty() ? "" : ", under " + prefix);
    }

    @Override
    public void close() {
        if (ownsClient) {
            s3.close();
        }
    }

    /** The object's head, or {@code null} when nothing is there. */
    private HeadObjectResponse head(String objectKey) throws IOException {
        try {
            return s3.headObject(request -> request.bucket(bucket).key(objectKey).overrideConfiguration(QUICK));
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            // HEAD has no body, so a missing object is a bare 404 rather than NoSuchKey.
            if (e.statusCode() == 404) {
                return null;
            }
            throw failure("read", objectKey, e);
        } catch (SdkException e) {
            throw failure("read", objectKey, e);
        }
    }

    /**
     * The object key for a storage key. The key is generated by the application; one that is
     * absolute, climbs out with {@code ..} or has an empty segment is refused, as the filesystem
     * store refuses one that leaves its root.
     */
    String objectKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Storage key is required.");
        }
        if (key.startsWith("/") || key.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("Storage key escapes the storage root.");
        }
        for (String segment : key.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Storage key escapes the storage root.");
            }
        }
        return prefix + key;
    }

    /**
     * A store that did not answer (no connection, a timeout) or answered with a server error is
     * {@link StorageUnavailableException}, which the API answers with 503. A 4xx is the store
     * refusing this request — a type its policy forbids, a key it will not take — and stays a
     * plain {@link IOException}: retrying later would not help.
     */
    private IOException failure(String action, String objectKey, SdkException e) {
        String status = e instanceof S3Exception s3e ? " (" + s3e.statusCode() + ")" : "";
        String message = "S3 file storage could not " + action + " " + bucket + "/" + objectKey
                + status + ": " + e.getMessage();
        boolean unavailable = e instanceof SdkClientException
                || (e instanceof S3Exception s3e && s3e.statusCode() >= 500);
        return unavailable ? new StorageUnavailableException(message, e) : new IOException(message, e);
    }
}
