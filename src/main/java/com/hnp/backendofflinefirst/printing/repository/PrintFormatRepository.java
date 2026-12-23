package com.hnp.backendofflinefirst.printing.repository;

import com.hnp.backendofflinefirst.printing.domain.PrintOwnerType;
import com.hnp.backendofflinefirst.printing.entity.PrintFormat;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PrintFormatRepository extends JpaRepository<PrintFormat, Long> {

    /** {@code ownerId} is 0 for the owner that has no id; the column pair is never both set. */
    @Query("""
            SELECT f FROM PrintFormat f
            WHERE f.ownerType = :type AND COALESCE(f.formDefinitionId, f.templateId, 0L) = :ownerId
            ORDER BY f.sortOrder, f.id
            """)
    List<PrintFormat> findForOwner(@Param("type") PrintOwnerType type, @Param("ownerId") Long ownerId);

    /** Serialises two people saving a version of one format, so version numbers never collide. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM PrintFormat f WHERE f.id = :id")
    Optional<PrintFormat> findForUpdate(@Param("id") Long id);

    /** The newest finished filing of a form: what a preview is tried on. */
    @Query(value = "SELECT id FROM form_submissions WHERE form_definition_id = :formId"
            + " AND status IN ('SUBMITTED', 'APPROVED') ORDER BY id DESC LIMIT 1", nativeQuery = true)
    Optional<Long> newestFiling(@Param("formId") Long formId);

    @Query(value = "SELECT id FROM log_sheets WHERE template_id = :templateId"
            + " AND status IN ('SUBMITTED', 'APPROVED') ORDER BY id DESC LIMIT 1", nativeQuery = true)
    Optional<Long> newestRoundOf(@Param("templateId") Long templateId);

    @Query(value = "SELECT id FROM log_sheets WHERE template_id IS NULL"
            + " AND status IN ('SUBMITTED', 'APPROVED') ORDER BY id DESC LIMIT 1", nativeQuery = true)
    Optional<Long> newestRoundWithoutTemplate();

    /** The classes of a round's assets, the most frequent first. */
    @Query(value = "SELECT c.name FROM log_sheet_entries e JOIN asset_classes c ON c.id = e.class_id"
            + " WHERE e.log_sheet_id = :sheetId GROUP BY c.name ORDER BY count(*) DESC, c.name", nativeQuery = true)
    List<String> classesOfRound(@Param("sheetId") Long sheetId);
}
