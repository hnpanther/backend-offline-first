package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.OutboundAction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface OutboundActionRepository extends JpaRepository<OutboundAction, Long> {

    List<OutboundAction> findAllByOrderByLabelAscIdAsc();

    boolean existsByTargetId(Long targetId);

    List<OutboundAction> findByFormDefinitionIdOrderByLabelAscIdAsc(Long formDefinitionId);

    /**
     * The working buttons of one kind of record this person's roles may see on this channel. The one
     * rule for «who sees a button»: a page, a tablet and a press all ask here. The button's own
     * conditions on the record are checked after it.
     */
    @Query(value = """
            SELECT a.* FROM outbound_actions a
              JOIN outbound_targets t ON t.id = a.target_id AND t.active
             WHERE a.active AND a.subject = :subject
               AND CASE WHEN :tablet THEN a.on_tablet ELSE a.on_panel END
               AND (a.form_definition_id IS NULL OR a.form_definition_id = :formId)
               AND (a.all_roles OR EXISTS (SELECT 1 FROM outbound_action_roles ar
                                             JOIN user_roles ur ON ur.role_id = ar.role_id
                                            WHERE ar.action_id = a.id AND ur.user_id = :userId))
             ORDER BY a.label, a.id
            """, nativeQuery = true)
    List<OutboundAction> findOffered(@Param("subject") String subject, @Param("formId") Long formId,
                                     @Param("tablet") boolean tablet, @Param("userId") Long userId);

    /** One row per (button, role): {@code action_id, role_id}. */
    @Query(value = "SELECT action_id, role_id FROM outbound_action_roles ORDER BY action_id, role_id", nativeQuery = true)
    List<Object[]> allRoleLinks();

    @Query(value = "SELECT role_id FROM outbound_action_roles WHERE action_id = :actionId ORDER BY role_id", nativeQuery = true)
    List<Long> roleIds(@Param("actionId") Long actionId);

    @Modifying
    @Query(value = "DELETE FROM outbound_action_roles WHERE action_id = :actionId", nativeQuery = true)
    void removeRoles(@Param("actionId") Long actionId);

    @Modifying
    @Query(value = "INSERT INTO outbound_action_roles (action_id, role_id) SELECT :actionId, id FROM roles WHERE id IN (:roleIds)",
            nativeQuery = true)
    void addRoles(@Param("actionId") Long actionId, @Param("roleIds") Collection<Long> roleIds);

    /** A role made as a copy of another sees the buttons the original sees. */
    @Modifying
    @Query(value = """
            INSERT INTO outbound_action_roles (action_id, role_id)
            SELECT action_id, :toRoleId FROM outbound_action_roles WHERE role_id = :fromRoleId
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void copyRole(@Param("fromRoleId") Long fromRoleId, @Param("toRoleId") Long toRoleId);
}
