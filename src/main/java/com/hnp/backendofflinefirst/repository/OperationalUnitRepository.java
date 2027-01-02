package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.OperationalUnit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OperationalUnitRepository extends JpaRepository<OperationalUnit, Long> {

    @Query("""
            SELECT u FROM OperationalUnit u
            WHERE LOWER(COALESCE(u.code, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                OR LOWER(COALESCE(u.name, '')) LIKE LOWER(CONCAT('%', :q, '%'))
            """)
    Page<OperationalUnit> search(@Param("q") String q, Pageable pageable);

    /** Same search, confined to an explicit id set — used by unit-scoped option endpoints. */
    @Query("""
            SELECT u FROM OperationalUnit u
            WHERE u.id IN :ids
              AND (LOWER(COALESCE(u.code, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                OR LOWER(COALESCE(u.name, '')) LIKE LOWER(CONCAT('%', :q, '%')))
            """)
    Page<OperationalUnit> searchInIds(@Param("q") String q,
                                      @Param("ids") Collection<Long> ids,
                                      Pageable pageable);

    Page<OperationalUnit> findByIdIn(Collection<Long> ids, Pageable pageable);
    /**
     * These units and every unit below them, at any depth. {@code UNION} drops a unit already reached, so
     * a loop in {@code parent_id} ends instead of running for ever.
     */
    @Query(value = """
            WITH RECURSIVE branch (id) AS (
                SELECT id FROM operational_units WHERE id IN (:ids)
                UNION
                SELECT child.id FROM operational_units child JOIN branch ON child.parent_id = branch.id
            )
            SELECT id FROM branch
            """, nativeQuery = true)
    List<Long> findIdsWithDescendants(@Param("ids") Collection<Long> ids);

    Optional<OperationalUnit> findByCode(String code);
    Optional<OperationalUnit> findByCodeIgnoreCase(String code);
    Optional<OperationalUnit> findByName(String name);
    List<OperationalUnit> findByParentId(Long parentId);
    boolean existsByParentId(Long parentId);
    List<OperationalUnit> findAllByOrderByIdDesc();

    /** Listed by a form's field of units, named to follow a filing up, or an owner or reporter of a need (V92). */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT EXISTS (SELECT 1 FROM form_submissions WHERE follow_up_unit_id = :id)
                OR EXISTS (SELECT 1 FROM maintenance_need_units WHERE unit_id = :id)
                OR EXISTS (SELECT 1 FROM form_fields WHERE data_type = 'unit' AND validation -> 'unitChoices' @> to_jsonb(CAST(:id AS bigint)))
            """, nativeQuery = true)
    boolean isNamedByForms(@org.springframework.data.repository.query.Param("id") Long id);
}
