package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.NeedActionRequestState;
import com.hnp.backendofflinefirst.entity.NeedActionRequest;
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

public interface NeedActionRequestRepository extends JpaRepository<NeedActionRequest, UUID> {

    List<NeedActionRequest> findByNeedIdOrderByRequestedAtDesc(Long needId);

    /**
     * Row-locked read for anything that moves a request's state: the delivery recording the
     * receiver's answer, the receiver reporting a later status through the integration API, and a
     * resend. Without it the delivery could read QUEUED, the receiver commit COMPLETED, and the
     * delivery then save ACCEPTED over it. Taken before any need row, so the order is always
     * request then need.
     */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM NeedActionRequest r WHERE r.id = :id")
    Optional<NeedActionRequest> findByIdForUpdate(@Param("id") UUID id);

    /** The open request an exclusive action already has on this need — what a second press is told about. */
    @Query("""
            SELECT r FROM NeedActionRequest r
            WHERE r.actionId = :actionId AND r.needId = :needId AND r.exclusive = true
              AND r.state IN (com.hnp.backendofflinefirst.domain.NeedActionRequestState.QUEUED,
                              com.hnp.backendofflinefirst.domain.NeedActionRequestState.SENT,
                              com.hnp.backendofflinefirst.domain.NeedActionRequestState.ACCEPTED)
            """)
    Optional<NeedActionRequest> findOpen(@Param("actionId") Long actionId, @Param("needId") Long needId);

    /**
     * Claims due requests for one pass. Only a request whose target still exists and is active is
     * claimed: one queued for a target switched off waits, unattempted, as an alarm delivery does.
     */
    @Query(value = """
            SELECT r.id FROM need_action_requests r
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
            UPDATE NeedActionRequest r
            SET r.nextAttemptAt = :leaseUntil, r.attempts = r.attempts + 1, r.lastAttemptAt = :now
            WHERE r.id IN :ids
            """)
    int lease(@Param("ids") Collection<UUID> ids, @Param("now") long now, @Param("leaseUntil") long leaseUntil);

    @Query("""
            SELECT r FROM NeedActionRequest r
            WHERE (:state IS NULL OR r.state = :state)
              AND (:actionId IS NULL OR r.actionId = :actionId)
              AND (:targetId IS NULL OR r.targetId = :targetId)
              AND (:needId IS NULL OR r.needId = :needId)
            ORDER BY r.requestedAt DESC, r.id
            """)
    Page<NeedActionRequest> search(@Param("state") NeedActionRequestState state,
                                   @Param("actionId") Long actionId,
                                   @Param("targetId") Long targetId,
                                   @Param("needId") Long needId,
                                   Pageable pageable);

    long countByState(NeedActionRequestState state);

    /** Resendable rows whose target still exists, oldest first — «ارسال دوبارهٔ همهٔ ناموفق‌ها». */
    @Query("""
            SELECT r.id FROM NeedActionRequest r
            WHERE r.state = com.hnp.backendofflinefirst.domain.NeedActionRequestState.FAILED
              AND r.targetId IS NOT NULL AND (:targetId IS NULL OR r.targetId = :targetId)
            ORDER BY r.requestedAt, r.id
            """)
    List<UUID> findFailedIds(@Param("targetId") Long targetId, Pageable pageable);

    /** The newest request of each need on a page — the need list's «درخواست خارجی» column. */
    @Query("""
            SELECT r FROM NeedActionRequest r
            WHERE r.needId IN :needIds
            ORDER BY r.needId, r.requestedAt DESC
            """)
    List<NeedActionRequest> findByNeedIds(@Param("needIds") Collection<Long> needIds);

    List<NeedActionRequest> findByTargetIdAndState(Long targetId, NeedActionRequestState state);
}
