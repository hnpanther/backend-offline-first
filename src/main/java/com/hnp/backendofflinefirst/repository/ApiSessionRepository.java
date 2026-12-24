package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.ApiSessionRevokeReason;
import com.hnp.backendofflinefirst.entity.ApiSession;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ApiSessionRepository extends JpaRepository<ApiSession, Long> {

    Optional<ApiSession> findByJti(String jti);

    /** Whether the user has signed in on a tablet again since this session. */
    boolean existsByUserIdAndIdGreaterThan(Long userId, Long id);

    /**
     * Records what the tablet holding this session has not delivered (V25). Scoped to the
     * session's own user, so a token can only ever describe its own row.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ApiSession s
               SET s.undeliveredCount = :count,
                   s.undeliveredOldestAt = :oldestAt,
                   s.backlogReportedAt = :now, s.wipeInventory = :inventory,
                   s.appVersion = COALESCE(:appVersion, s.appVersion)
             WHERE s.jti = :jti AND s.userId = :userId
            """)
    int recordBacklog(@Param("jti") String jti,
                      @Param("userId") Long userId,
                      @Param("count") int count,
                      @Param("oldestAt") Long oldestAt,
                      @Param("inventory") String inventory,
                      @Param("appVersion") String appVersion,
                      @Param("now") long now);

    /** The latest backlog a tablet reported, per enrolled device — for the devices page (V28). */
    interface DeviceBacklogRow {
        Long getDeviceId();

        Integer getUndeliveredCount();

        Long getUndeliveredOldestAt();

        Long getBacklogReportedAt();

        String getWipeInventory();

        default int getWipeCount() {
            String counts = getWipeInventory();
            if (counts == null) return getUndeliveredCount() == null ? 0 : getUndeliveredCount();
            return java.util.Arrays.stream(counts.split(" / ")).mapToInt(Integer::parseInt).sum();
        }

        String getUsername();
    }

    /**
     * For each of these devices, the most recent backlog any session on it reported (V25's
     * columns), and who was signed in when it did.
     *
     * <p>Any session, live or not: a device is shared between shifts and revoking it ends every
     * session on it, so «the live session's report» would be empty exactly when an administrator
     * is deciding whether to wipe it. One query for the whole page — {@code DISTINCT ON} keeps the
     * newest row per device — rather than one per row.
     */
    @Query(value = """
            SELECT DISTINCT ON (s.device_id)
                   s.device_id             AS deviceId,
                   s.undelivered_count     AS undeliveredCount,
                   s.undelivered_oldest_at AS undeliveredOldestAt,
                   s.backlog_reported_at   AS backlogReportedAt,
                   s.wipe_inventory        AS wipeInventory,
                   s.username              AS username
              FROM api_sessions s
             WHERE s.device_id IN (:deviceIds)
               AND s.backlog_reported_at IS NOT NULL
             ORDER BY s.device_id, s.backlog_reported_at DESC, s.id DESC
            """, nativeQuery = true)
    List<DeviceBacklogRow> latestBacklogForDevices(@Param("deviceIds") java.util.Collection<Long> deviceIds);

    /** Sessions that may still authenticate a request for this user. */
    @Query("""
            SELECT s FROM ApiSession s
            WHERE s.userId = :userId
              AND s.revokedAt IS NULL
              AND s.expiresAt > :now
            """)
    List<ApiSession> findActiveByUserId(@Param("userId") Long userId, @Param("now") long now);

    /**
     * Serialises session changes for one user, for the rest of the calling transaction.
     *
     * <h2>Why a lock and not just the unique index</h2>
     *
     * <p>Registering a session is read-then-write: close whatever the user still holds, then
     * insert the new row. Under READ COMMITTED two concurrent logins both read "nothing active"
     * — neither sees the other's uncommitted insert — and both insert, leaving one user with two
     * live tokens and the documented one-device rule quietly false.
     *
     * <p>{@code ux_api_sessions_one_active} makes that impossible, but on its own it turns the
     * race into a <b>failed login</b>: the loser's insert violates the index. The lock is what
     * makes the loser wait, see the winner's row, supersede it, and succeed — so the last login
     * wins, which is the behaviour the rule promises.
     *
     * <p>Transaction-scoped, so it is released on commit or rollback with nothing to unwind.
     * The first argument namespaces the lock to this concern; the second is the user id, so two
     * different users never wait on each other.
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(:namespace, :userId)) AS locked",
           nativeQuery = true)
    Integer lockUserForSessionChange(@Param("namespace") int namespace, @Param("userId") int userId);

    /**
     * Closes <b>every</b> unrevoked session of one user, expired ones included.
     *
     * <h2>Two reasons this is a bulk statement and not a load-then-save</h2>
     *
     * <p><b>Ordering.</b> {@code ApiSession#id} is {@code IDENTITY}, so {@code save()} of the new
     * row issues its INSERT immediately, while dirty entities are only flushed later — Hibernate
     * runs inserts before updates. Revoking by loading entities therefore left the old row still
     * unrevoked at the moment the new one was inserted, which the unique index would reject on
     * every ordinary re-login. A {@code @Modifying} statement runs at once, in the right order.
     *
     * <p><b>Expiry.</b> The index is {@code WHERE revoked_at IS NULL}, and a partial index cannot
     * consult the clock, so an <em>expired but unrevoked</em> row is still in it. Superseding only
     * the unexpired ones — which is what {@link #findActiveByUserId} returns — would leave such a
     * row behind to block the next login. Marking it superseded changes nothing observable: a
     * session past its expiry already authenticates nothing.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ApiSession s
               SET s.revokedAt = :now, s.revokeReason = :reason
             WHERE s.userId = :userId
               AND s.revokedAt IS NULL
            """)
    int supersedeAllForUser(@Param("userId") Long userId,
                            @Param("now") long now,
                            @Param("reason") ApiSessionRevokeReason reason);

    /**
     * Revokes every still-unrevoked session issued on one device.
     *
     * <p>This is the whole of how revoking a device takes effect: the per-request check asks only
     * whether a {@code jti} has a live row, so ending the rows ends the device's access at its
     * next call, without the authentication path learning anything about devices. Expired rows
     * are included for the reason {@link #supersedeAllForUser} gives.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ApiSession s
               SET s.revokedAt = :now, s.revokedBy = :actorUserId, s.revokeReason = :reason
             WHERE s.deviceId = :deviceId
               AND s.revokedAt IS NULL
            """)
    int revokeAllForDevice(@Param("deviceId") Long deviceId,
                           @Param("now") long now,
                           @Param("actorUserId") Long actorUserId,
                           @Param("reason") ApiSessionRevokeReason reason);

    @Query("SELECT COUNT(s) FROM ApiSession s WHERE s.deviceId = :deviceId AND s.revokedAt IS NULL AND s.expiresAt > :now")
    long countActiveForDevice(@Param("deviceId") Long deviceId, @Param("now") long now);

    @Query("""
            SELECT s FROM ApiSession s
            WHERE LOWER(COALESCE(s.username, '')) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(COALESCE(s.deviceLabel, '')) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(COALESCE(s.ipAddress, '')) LIKE LOWER(CONCAT('%', :q, '%'))
            """)
    Page<ApiSession> search(@Param("q") String q, Pageable pageable);

    /**
     * Active-only listing (the default admin view).
     * <p>
     * Kept separate from {@link #searchActive} rather than folded into one query with a
     * nullable term: PostgreSQL infers {@code bytea} for an untyped null bind and then
     * {@code lower(?)} fails to resolve.
     */
    @Query("""
            SELECT s FROM ApiSession s
            WHERE s.revokedAt IS NULL
              AND s.expiresAt > :now
            """)
    Page<ApiSession> findActive(@Param("now") long now, Pageable pageable);

    @Query("""
            SELECT s FROM ApiSession s
            WHERE s.revokedAt IS NULL
              AND s.expiresAt > :now
              AND (LOWER(COALESCE(s.username, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(COALESCE(s.deviceLabel, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(COALESCE(s.ipAddress, '')) LIKE LOWER(CONCAT('%', :q, '%')))
            """)
    Page<ApiSession> searchActive(@Param("q") String q, @Param("now") long now, Pageable pageable);

    long countByRevokedAtIsNullAndExpiresAtGreaterThan(long now);
}
