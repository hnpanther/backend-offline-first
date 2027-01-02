package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.FormDefinition;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FormDefinitionRepository extends JpaRepository<FormDefinition, Long> {

    boolean existsByIdAndActiveTrue(Long id);

    Optional<FormDefinition> findByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCaseAndIdNot(String code, Long id);

    @Query("""
            SELECT f FROM FormDefinition f
            WHERE (:q = '' OR LOWER(f.code) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(f.title) LIKE LOWER(CONCAT('%', :q, '%')))
            ORDER BY f.id DESC
            """)
    Page<FormDefinition> search(@Param("q") String q, Pageable pageable);

    List<FormDefinition> findByActiveTrueOrderByTitleAsc();

    /**
     * Forms looked up by number (V74), active or not: a form switched off for new filings still has
     * permits in force. Few rows — a plant has a handful of permit forms.
     */
    @Query("SELECT f FROM FormDefinition f WHERE f.verificationProfile IS NOT NULL ORDER BY f.title")
    List<FormDefinition> findWithVerificationProfile();

    @Query("""
            SELECT f FROM FormDefinition f WHERE f.active = TRUE AND EXISTS
            (SELECT u FROM FormDefinitionUnit u WHERE u.formDefinitionId = f.id)
            ORDER BY f.title, f.id
            """)
    List<FormDefinition> findActiveWithUnitLinks();

    @Query("""
            SELECT DISTINCT f FROM FormDefinition f
            JOIN FormDefinitionUnit u ON u.formDefinitionId = f.id
            WHERE f.active = TRUE
              AND u.operationalUnitId IN :unitIds
            ORDER BY f.title ASC
            """)
    List<FormDefinition> findActiveLinkedToAnyUnit(@Param("unitIds") Collection<Long> unitIds);

    /** Forms with a filing referred to one of these units (V92); one look into {@code idx_form_submissions_form_follow_up} per form. */
    @Query("""
            SELECT f FROM FormDefinition f
            WHERE f.active = TRUE AND EXISTS (SELECT 1 FROM FormSubmission s
                                               WHERE s.formDefinitionId = f.id AND s.followUpUnitId IN :unitIds)
            """)
    List<FormDefinition> findActiveReferredToAnyUnit(@Param("unitIds") Collection<Long> unitIds);
}
