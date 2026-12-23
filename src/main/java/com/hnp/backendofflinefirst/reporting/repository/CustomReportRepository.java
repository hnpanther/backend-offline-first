package com.hnp.backendofflinefirst.reporting.repository;

import com.hnp.backendofflinefirst.reporting.entity.CustomReport;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface CustomReportRepository extends JpaRepository<CustomReport, Long> {

    List<CustomReport> findAllByOrderByCategoryAscTitleAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM CustomReport r WHERE r.id = :id")
    Optional<CustomReport> findForUpdate(@Param("id") Long id);

    boolean existsByTitleIgnoreCaseAndIdNot(String title, Long id);

    /** What the check found, unless the author published something else meanwhile. */
    @Transactional
    @Modifying
    @Query("UPDATE CustomReport r SET r.reviewBlocking = :blocking, r.reviewNote = :note WHERE r.id = :id AND r.publishedVersionId = :versionId")
    void review(@Param("id") Long id, @Param("versionId") Long versionId, @Param("blocking") boolean blocking, @Param("note") String note);

    /** The published reports one of this person's roles was given. */
    @Query(value = """
            SELECT r.* FROM custom_reports r
             WHERE r.state = 'PUBLISHED'
               AND EXISTS (SELECT 1 FROM custom_report_roles rr JOIN user_roles ur ON ur.role_id = rr.role_id
                            WHERE rr.report_id = r.id AND ur.user_id = :userId)
             ORDER BY COALESCE(r.category, ''), r.title
            """, nativeQuery = true)
    List<CustomReport> findPublishedFor(@Param("userId") Long userId);

    @Query(value = "SELECT role_id FROM custom_report_roles WHERE report_id = :reportId", nativeQuery = true)
    List<Long> roleIds(@Param("reportId") Long reportId);

    @Modifying
    @Query(value = "DELETE FROM custom_report_roles WHERE report_id = :reportId", nativeQuery = true)
    void removeRoles(@Param("reportId") Long reportId);

    @Modifying
    @Query(value = "INSERT INTO custom_report_roles (report_id, role_id) SELECT :reportId, id FROM roles WHERE id IN (:roleIds)",
            nativeQuery = true)
    void addRoles(@Param("reportId") Long reportId, @Param("roleIds") List<Long> roleIds);
}
