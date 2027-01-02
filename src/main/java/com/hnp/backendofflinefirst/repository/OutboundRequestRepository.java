package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.OutboundRequestState;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboundRequestRepository extends JpaRepository<OutboundRequest, UUID> {

    /** Every request about one record, newest first. Years of them for an asset: a page reads {@link #findRecent}. */
    List<OutboundRequest> findBySubjectAndRecordIdOrderByRequestedAtDesc(OutboundSubjectType subject, Long recordId);

    /** The newest requests about one record, in an order two requests of one millisecond cannot change. */
    @Query("SELECT r FROM OutboundRequest r WHERE r.subject = :subject AND r.recordId = :recordId ORDER BY r.requestedAt DESC, r.id DESC")
    List<OutboundRequest> findRecent(@Param("subject") OutboundSubjectType subject, @Param("recordId") Long recordId, Pageable limit);

    long countBySubjectAndRecordId(OutboundSubjectType subject, Long recordId);

    /** What must be on the page whatever its age: a request still open there, and the ones asked for by id. */
    @Query("""
            SELECT r FROM OutboundRequest r
            WHERE r.subject = :subject AND r.recordId = :recordId
              AND (r.id IN :ids OR (r.exclusive = true
                   AND r.state IN (com.hnp.backendofflinefirst.domain.OutboundRequestState.QUEUED,
                                   com.hnp.backendofflinefirst.domain.OutboundRequestState.SENT,
                                   com.hnp.backendofflinefirst.domain.OutboundRequestState.ACCEPTED)))
            ORDER BY r.requestedAt DESC, r.id DESC
            """)
    List<OutboundRequest> findOpenOrNamed(@Param("subject") OutboundSubjectType subject, @Param("recordId") Long recordId,
                                          @Param("ids") Collection<UUID> ids);

    /** The newest request of every asset of a round, for the round's own page. */
    @Query(value = """
            SELECT DISTINCT ON (r.log_sheet_entry_id) r.* FROM outbound_requests r
            WHERE r.log_sheet_id = :logSheetId AND r.log_sheet_entry_id IS NOT NULL
            ORDER BY r.log_sheet_entry_id, r.requested_at DESC, r.id DESC
            """, nativeQuery = true)
    List<OutboundRequest> findLatestOfRoundAssets(@Param("logSheetId") Long logSheetId);

    Optional<OutboundRequest> findFirstByActionIdAndRecordIdOrderByRequestedAtDesc(Long actionId, Long recordId);

    /**
     * Row-locked read for anything that moves a request's state: the delivery recording the
     * receiver's answer, the receiver reporting a later status through the integration API, and a
     * resend. Without it the delivery could read QUEUED, the receiver commit COMPLETED, and the
     * delivery then save ACCEPTED over it. Taken before any record row, so the order is always
     * request then record.
     */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM OutboundRequest r WHERE r.id = :id")
    Optional<OutboundRequest> findByIdForUpdate(@Param("id") UUID id);

    /** The open request an exclusive action already has on this record — what a second press is told about. */
    @Query("""
            SELECT r FROM OutboundRequest r
            WHERE r.actionId = :actionId AND r.recordId = :recordId AND r.exclusive = true
              AND r.state IN (com.hnp.backendofflinefirst.domain.OutboundRequestState.QUEUED,
                              com.hnp.backendofflinefirst.domain.OutboundRequestState.SENT,
                              com.hnp.backendofflinefirst.domain.OutboundRequestState.ACCEPTED)
            """)
    Optional<OutboundRequest> findOpen(@Param("actionId") Long actionId, @Param("recordId") Long recordId);

    /**
     * Claims due requests for one pass. Only a request whose target still exists and is active is
     * claimed: one queued for a target switched off waits, unattempted, as an alarm delivery does.
     */
    @Query(value = """
            SELECT r.id FROM outbound_requests r
            JOIN outbound_targets t ON t.id = r.target_id AND t.active
            WHERE r.state = 'QUEUED' AND r.next_attempt_at <= :now
            ORDER BY r.next_attempt_at, r.id
            LIMIT :limit
            FOR UPDATE OF r SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> lockDue(@Param("now") long now, @Param("limit") int limit);

    /** Leases the claimed rows and counts the attempt before the request is made. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE OutboundRequest r
            SET r.nextAttemptAt = :leaseUntil, r.attempts = r.attempts + 1, r.lastAttemptAt = :now
            WHERE r.id IN :ids
            """)
    int lease(@Param("ids") Collection<UUID> ids, @Param("now") long now, @Param("leaseUntil") long leaseUntil);

    /**
     * Makes every waiting request of a target due now. One being sent is left alone: its attempt is
     * counted before the POST and its row is written again only after it.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE OutboundRequest r SET r.nextAttemptAt = :now
            WHERE r.targetId = :targetId AND r.nextAttemptAt > :now
              AND r.state = com.hnp.backendofflinefirst.domain.OutboundRequestState.QUEUED
              AND (r.lastAttemptAt IS NULL OR r.lastAttemptAt <= r.updatedAt)
            """)
    int makeDue(@Param("targetId") Long targetId, @Param("now") long now);

    @Query("""
            SELECT r FROM OutboundRequest r
            WHERE (:state IS NULL OR r.state = :state)
              AND (:actionId IS NULL OR r.actionId = :actionId)
              AND (:targetId IS NULL OR r.targetId = :targetId)
              AND (:subject IS NULL OR r.subject = :subject)
              AND (:recordId IS NULL OR r.recordId = :recordId)
            ORDER BY r.requestedAt DESC, r.id
            """)
    Page<OutboundRequest> search(@Param("state") OutboundRequestState state,
                                   @Param("actionId") Long actionId,
                                   @Param("targetId") Long targetId,
                                   @Param("subject") OutboundSubjectType subject,
                                   @Param("recordId") Long recordId,
                                   Pageable pageable);

    long countByState(OutboundRequestState state);

    /** Resendable rows whose target still exists, oldest first — «ارسال دوبارهٔ همهٔ ناموفق‌ها». */
    @Query("""
            SELECT r.id FROM OutboundRequest r
            WHERE r.state = com.hnp.backendofflinefirst.domain.OutboundRequestState.FAILED
              AND r.targetId IS NOT NULL AND (:targetId IS NULL OR r.targetId = :targetId)
            ORDER BY r.requestedAt, r.id
            """)
    List<UUID> findFailedIds(@Param("targetId") Long targetId, Pageable pageable);

    /** The newest request of each need on a page — the need list's «درخواست خارجی» column. */
    @Query(value = """
            SELECT DISTINCT ON (r.need_id) r.* FROM outbound_requests r
            WHERE r.need_id IN (:needIds)
            ORDER BY r.need_id, r.requested_at DESC, r.id DESC
            """, nativeQuery = true)
    List<OutboundRequest> findLatestByNeedIds(@Param("needIds") Collection<Long> needIds);

    List<OutboundRequest> findByTargetIdAndState(Long targetId, OutboundRequestState state);
}
