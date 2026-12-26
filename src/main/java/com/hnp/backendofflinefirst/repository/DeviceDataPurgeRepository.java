package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.DeviceDataPurgeKind;
import com.hnp.backendofflinefirst.entity.DeviceDataPurge;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Set;

public interface DeviceDataPurgeRepository extends JpaRepository<DeviceDataPurge, Long> {

    /** Which of these reports are already here — a report re-sent after a lost answer. */
    @Query("SELECT p.clientId FROM DeviceDataPurge p WHERE p.clientId IN :clientIds")
    Set<String> findStoredClientIds(@Param("clientIds") Collection<String> clientIds);

    long countByReportedByUserIdAndReceivedAtGreaterThan(Long userId, long since);

    /** One batch of reports older than the audit retention, by the time they arrived. */
    @Modifying
    @Query(value = """
            DELETE FROM device_data_purges
             WHERE id IN (SELECT id FROM device_data_purges
                           WHERE received_at < :cutoff
                           ORDER BY id
                           LIMIT :batchSize)
            """, nativeQuery = true)
    int deleteBatchBefore(@Param("cutoff") long cutoff, @Param("batchSize") int batchSize);

    /** {@code q} is matched as a substring; an empty one matches every row. */
    @Query("""
            SELECT p FROM DeviceDataPurge p
             WHERE p.kind IN :kinds
               AND (:q = ''
                    OR LOWER(COALESCE(p.title, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                    OR LOWER(COALESCE(p.ownerUsername, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                    OR LOWER(COALESCE(p.reportedByUsername, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                    OR LOWER(COALESCE(p.deviceLabel, '')) LIKE LOWER(CONCAT('%', :q, '%')))
            """)
    Page<DeviceDataPurge> search(@Param("q") String q, @Param("kinds") Collection<DeviceDataPurgeKind> kinds,
                                 Pageable pageable);
}
