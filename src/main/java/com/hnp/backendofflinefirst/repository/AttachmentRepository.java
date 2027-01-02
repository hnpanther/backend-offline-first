package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.Attachment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface AttachmentRepository extends JpaRepository<Attachment, String> {

    /**
     * All media for one field of a sheet's <b>own</b> form — the rows with no asset.
     *
     * <p>Served by {@code idx_attachments_sheet_field}, which is partial on
     * {@code asset_id IS NULL}: round-level media is the rare case, so the index stays
     * proportional to it rather than to the whole table.
     */
    List<Attachment> findByLogSheetIdAndFieldKeyAndAssetIdIsNull(Long logSheetId, String fieldKey);

    List<Attachment> findByLogSheetIdAndAssetIdOrderByUploadedAtAsc(Long logSheetId, Long assetId);

    List<Attachment> findByLogSheetIdOrderByUploadedAtAsc(Long logSheetId);

    List<Attachment> findByLogSheetIdAndAssetIdAndFieldKey(Long logSheetId, Long assetId, String fieldKey);

    /** How many live files each of these rounds has: {@code [logSheetId, count]}. */
    @Query("SELECT a.logSheetId, count(a) FROM Attachment a WHERE a.logSheetId IN :logSheetIds AND a.voidSubmissionId IS NULL GROUP BY a.logSheetId")
    List<Object[]> countLivePerLogSheet(@Param("logSheetIds") java.util.Collection<Long> logSheetIds);

    interface QuarantineCandidate {
        String getId();
        Long getLogSheetId();
    }

    @Query("SELECT a.id AS id, a.logSheetId AS logSheetId FROM Attachment a WHERE a.reclaimedAt <= :cutoff ORDER BY a.reclaimedAt, a.id")
    List<QuarantineCandidate> expiredQuarantine(@Param("cutoff") long cutoff, Pageable page);

    boolean existsByIdAndFormSubmissionIdAndFieldKey(String id, Long formSubmissionId, String fieldKey);

    List<Attachment> findByFormSubmissionIdAndFieldKey(Long formSubmissionId, String fieldKey);

    List<Attachment> findByFormSubmissionIdAndFieldKeyAndLineRowIdAndLineColumnKey(
            Long formSubmissionId, String fieldKey, String lineRowId, String lineColumnKey);

    List<Attachment> findByFormSubmissionIdOrderByUploadedAtAsc(Long formSubmissionId);

    /**
     * Which of these storage keys a row still references.
     *
     * <p>The orphan sweep's one hot query: it asks in batches rather than per file, because a
     * year of uploads is a six-figure file count and one round trip each would be untenable.
     */
    @Query("SELECT a.storageKey FROM Attachment a WHERE a.storageKey IN :keys")
    List<String> findStorageKeysIn(@Param("keys") Collection<String> keys);

    /**
     * Every row's storage key, one page at a time.
     *
     * <p>The sweep has to ask the filesystem about each row, and the caller that needed this used
     * {@code findAll()} — every attachment row hydrated into heap before the first question was
     * asked. That is the shape that took the login page down with {@code OutOfMemoryError}
     * (gotcha 9b-2); it only looks harmless here because the table is small today. A key is a
     * short string and a page of them is bounded, so the sweep's memory no longer tracks the
     * plant's photo count.
     *
     * <p>In key order, not id order: a key starts with its upload day, so a page is a run of
     * neighbouring days, and an S3 store answers «which of these exist» with one listing per day
     * rather than one request per row ({@code BlobStore.existing}). The id is a random UUID, so
     * id order scattered every page across the whole history. {@code uk_attachments_storage_key}
     * serves the order.
     */
    @Query("SELECT a.storageKey FROM Attachment a ORDER BY a.storageKey")
    Page<String> findAllStorageKeys(Pageable pageable);

    /** A stage's photographs that a use claimed (V75), oldest first. */
    List<Attachment> findByVerificationUseIdInOrderByUploadedAtAsc(java.util.Collection<Long> useIds);

    /** What one lookup holds, unclaimed, for one stage field: the per-field ceiling (V75). */
    long countByVerificationCheckIdAndVerificationStageAndFieldKeyAndVerificationUseIdIsNull(
            Long checkId, String stage, String fieldKey);

    /** Stage photographs never claimed by a use, uploaded before the cutoff (the nightly sweep). */
    @Query("SELECT a.id FROM Attachment a WHERE a.verificationCheckId IS NOT NULL AND a.verificationUseId IS NULL"
            + " AND a.uploadedAt < :cutoff ORDER BY a.uploadedAt")
    List<String> unclaimedVerificationFiles(@org.springframework.data.repository.query.Param("cutoff") long cutoff,
                                            Pageable page);
}
