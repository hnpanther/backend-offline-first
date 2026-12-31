package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    @Query("""
            SELECT u FROM User u
            WHERE LOWER(u.username) LIKE LOWER(CONCAT('%', :q, '%'))
                OR LOWER(COALESCE(u.fullName, '')) LIKE LOWER(CONCAT('%', :q, '%'))
            """)
    Page<User> search(@Param("q") String q, Pageable pageable);

    /** A person as a list or a picker shows them, without the rest of the row. */
    record UserLabel(Long id, String username, String fullName, boolean active) {
        public String label() {
            return fullName != null && !fullName.isBlank() ? fullName : username;
        }
    }

    @Query("SELECT new com.hnp.backendofflinefirst.repository.UserRepository$UserLabel("
            + "u.id, u.username, u.fullName, u.active) FROM User u WHERE u.id IN :ids")
    java.util.List<UserLabel> findLabelsByIdIn(@Param("ids") java.util.Collection<Long> ids);

    /** @param like written by {@code PersianSearchNormalizer} and wrapped in {@code %}; never null (AGENTS.md #13) */
    @Query("SELECT new com.hnp.backendofflinefirst.repository.UserRepository$UserLabel("
            + "u.id, u.username, u.fullName, u.active) FROM User u "
            + "WHERE cast(function('asset_search_norm', concat(u.username, ' ', COALESCE(u.fullName, ''))) as string) LIKE :like ESCAPE '!' "
            + "ORDER BY u.active DESC, u.fullName, u.username, u.id")
    java.util.List<UserLabel> searchLabels(@Param("like") String like, Pageable pageable);

    /**
     * The people the log-sheet list's «مسئول» filter may offer: anyone who holds, or held, a
     * round in a unit the viewer can see.
     *
     * <p><b>Not every user.</b> A scoped supervisor's picker that listed the whole plant's staff
     * would be a directory of people in other units, which no other page of theirs shows — the
     * filter is about rounds, so its options are derived from rounds. For each user the name
     * matched, the {@code EXISTS} is one probe of {@code idx_log_sheets_assignee_user_id}.
     *
     * @param like     already lower-cased and wrapped in {@code %}; never null, so the bound
     *                 parameter is typed as text (AGENTS.md #13 / §9d)
     * @param unitIds  the viewer's visible units, or null for unrestricted
     */
    @Query("""
            SELECT u FROM User u
            WHERE (LOWER(u.username) LIKE :like OR LOWER(COALESCE(u.fullName, '')) LIKE :like)
              AND EXISTS (SELECT 1 FROM LogSheet s
                          WHERE s.assigneeUserId = u.id
                            AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds))
            ORDER BY u.fullName, u.username
            """)
    java.util.List<User> searchAssigneesOfVisibleSheets(@Param("like") String like,
                                              @Param("unitIds") java.util.Collection<Long> unitIds,
                                              Pageable pageable);

    /**
     * One user, only if {@link #searchAssigneesOfVisibleSheets} could have offered them — the
     * label a reloaded filter shows. Without the same {@code EXISTS}, typing any id into the URL
     * would print that person's name on the page whatever unit they work in.
     */
    @Query("""
            SELECT u FROM User u
            WHERE u.id = :id
              AND EXISTS (SELECT 1 FROM LogSheet s
                          WHERE s.assigneeUserId = u.id
                            AND (:unitIds IS NULL OR s.operationalUnitId IN :unitIds))
            """)
    Optional<User> findAssigneeOfVisibleSheets(@Param("id") Long id,
                                               @Param("unitIds") java.util.Collection<Long> unitIds);
    /**
     * Active accounts with a local password (LOCAL or HYBRID) whose roles grant this permission.
     * Asked by permission, never by role name, so a duplicated administrator role is found too
     * (issue R-12, NoRoleCodeAuthorizationTest).
     */
    @Query("""
            SELECT u FROM User u
            WHERE u.active = TRUE
              AND u.authType <> com.hnp.backendofflinefirst.entity.UserAuthType.ACTIVE_DIRECTORY
              AND EXISTS (
                    SELECT 1 FROM UserRole ur, RolePermission rp, Permission p
                    WHERE ur.userId = u.id AND rp.roleId = ur.roleId
                      AND p.id = rp.permissionId AND p.code = :permission)
            """)
    java.util.List<User> findActiveLocalPasswordHoldersOf(@Param("permission") String permission);

    Optional<User> findByUsername(String username);
    boolean existsByUsername(String username);
    Optional<User> findByPersonnelCodeIgnoreCase(String personnelCode);
    Optional<User> findByNationalCode(String nationalCode);
    Optional<User> findByPhoneNumber(String phoneNumber);
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByIdInAndOtpEnabledFalse(java.util.Collection<Long> ids);
    Optional<User> findByNfcTagIdIgnoreCase(String nfcTagId);
    java.util.List<User> findAllByOrderByIdDesc();

    /**
     * Whether <b>anything at all</b> still points at this user — the question the delete guard
     * has to answer before it touches a thing.
     *
     * <h2>Why one query with a written-out list</h2>
     *
     * <p>Every foreign key into {@code users} is {@code ON DELETE RESTRICT} except the two the
     * service clears itself ({@code api_sessions}, {@code user_roles}), which is the right
     * design and the reason this system can never do what the user feared: deleting a person
     * cannot take their work with it, because the database refuses the delete instead.
     *
     * <p>But the database refusing is the <b>last</b> line, not the first. By the time it fires
     * the service has already expired that user's web sessions through Spring Security's
     * in-memory registry, which <b>no transaction rolls back</b> — so a refused delete logged a
     * working operator out of the panel, and the message they got was the generic «خطای
     * یکپارچگی ارجاعی» rather than "this user has worked here; deactivate them instead". That is
     * what this closes.
     *
     * <p>Listed by hand rather than generated from the catalogue so it can be read and audited,
     * and <b>kept honest by a test</b>: {@code UserDeleteReferenceIntegrityTest} reads every
     * RESTRICT foreign key to {@code users} out of {@code information_schema} and fails if this
     * query does not mention one. Add a column that references a user and that test tells you
     * to come here — which is the only way a list like this stays true.
     *
     * <p>One statement rather than fourteen {@code existsBy…} calls: it is a page in the admin
     * panel, every arm short-circuits in PostgreSQL, and fourteen round trips to answer one
     * yes/no is a cost paid on every delete attempt.
     */
    @Query(value = """
            SELECT
                   EXISTS (SELECT 1 FROM log_sheets            WHERE assignee_user_id            = :userId)
                OR EXISTS (SELECT 1 FROM log_sheets            WHERE assigned_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM log_sheets            WHERE completed_by_user_id        = :userId)
                OR EXISTS (SELECT 1 FROM log_sheets            WHERE draft_saved_by_user_id      = :userId)
                OR EXISTS (SELECT 1 FROM log_sheets            WHERE approved_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM log_sheets            WHERE sheet_form_filled_by_user_id = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_entries     WHERE filled_by_user_id           = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_entry_revisions WHERE recorded_by_user_id     = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_entry_revisions WHERE superseded_by_user_id   = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_revisions   WHERE recorded_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_revisions   WHERE superseded_by_user_id       = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_action_log  WHERE actor_user_id               = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_action_log  WHERE from_user_id                = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_action_log  WHERE to_user_id                  = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_void_submissions WHERE submitted_by_user_id   = :userId)
                OR EXISTS (SELECT 1 FROM attachments           WHERE created_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM nfc_fault_reports     WHERE reported_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM nfc_fault_reports     WHERE reviewed_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM asset_status_history  WHERE actor_user_id               = :userId)
                OR EXISTS (SELECT 1 FROM asset_activation_history WHERE actor_user_id            = :userId)
                OR EXISTS (SELECT 1 FROM asset_status_change_requests WHERE requested_by_user_id = :userId)
                OR EXISTS (SELECT 1 FROM asset_status_change_requests WHERE decided_by_user_id   = :userId)
                OR EXISTS (SELECT 1 FROM reference_documents   WHERE uploaded_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM audit_log             WHERE actor_user_id               = :userId)
                OR EXISTS (SELECT 1 FROM import_jobs           WHERE submitted_by_user_id        = :userId)
                OR EXISTS (SELECT 1 FROM api_keys              WHERE created_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM api_keys              WHERE revoked_by                  = :userId)
                OR EXISTS (SELECT 1 FROM devices               WHERE code_issued_by              = :userId)
                OR EXISTS (SELECT 1 FROM devices               WHERE approved_by                 = :userId)
                OR EXISTS (SELECT 1 FROM devices               WHERE revoked_by                  = :userId)
                OR EXISTS (SELECT 1 FROM devices               WHERE wipe_requested_by           = :userId)
                OR EXISTS (SELECT 1 FROM mobile_inventory_items WHERE created_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM mobile_inventory_items WHERE custodian_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM mobile_inventory_enrolments WHERE linked_by_user_id     = :userId)
                OR EXISTS (SELECT 1 FROM mobile_inventory_enrolments WHERE unlinked_by_user_id   = :userId)
                OR EXISTS (SELECT 1 FROM mobile_inventory_events WHERE actor_user_id             = :userId)
                OR EXISTS (SELECT 1 FROM tablet_watch_exclusions WHERE excluded_by_user_id       = :userId)
                OR EXISTS (SELECT 1 FROM tablet_watch_exclusions WHERE ended_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM lookup_list_imports   WHERE actor_user_id               = :userId)
                OR EXISTS (SELECT 1 FROM lookup_downloads      WHERE user_id                     = :userId)
                OR EXISTS (SELECT 1 FROM form_definitions      WHERE created_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM form_submissions      WHERE reported_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM form_submissions      WHERE last_saved_by_user_id       = :userId)
                OR EXISTS (SELECT 1 FROM form_submissions      WHERE approved_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM form_submission_action_log WHERE actor_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM form_submission_revisions WHERE recorded_by_user_id     = :userId)
                OR EXISTS (SELECT 1 FROM form_submission_revisions WHERE superseded_by_user_id   = :userId)
                OR EXISTS (SELECT 1 FROM asset_maintenance_needs WHERE raised_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM asset_maintenance_needs WHERE started_by_user_id        = :userId)
                OR EXISTS (SELECT 1 FROM asset_maintenance_needs WHERE closed_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM asset_maintenance_need_events WHERE actor_user_id       = :userId)
                OR EXISTS (SELECT 1 FROM asset_conditions      WHERE reviewed_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM asset_condition_events WHERE actor_user_id              = :userId)
                OR EXISTS (SELECT 1 FROM need_action_requests  WHERE requested_by_user_id        = :userId)
                OR EXISTS (SELECT 1 FROM form_verification_checks WHERE user_id                  = :userId)
                OR EXISTS (SELECT 1 FROM form_verification_uses WHERE used_by_user_id            = :userId)
                OR EXISTS (SELECT 1 FROM device_data_purges    WHERE reported_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM print_formats         WHERE created_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM print_format_versions WHERE created_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM custom_reports        WHERE created_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM custom_report_versions WHERE created_by_user_id         = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_excuses     WHERE requested_by_user_id        = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_excuses     WHERE decided_by_user_id          = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_excuses     WHERE withdrawn_by_user_id        = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_excuse_events WHERE created_by_user_id        = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_excuse_events WHERE cancelled_by_user_id      = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_void_submissions WHERE accepted_by_user_id    = :userId)
                OR EXISTS (SELECT 1 FROM log_sheet_reading_decisions WHERE decided_by_user_id    = :userId)
                OR EXISTS (SELECT 1 FROM device_clock_reports  WHERE user_id                     = :userId)
                OR EXISTS (SELECT 1 FROM otp_settings          WHERE updated_by_user_id          = :userId)
            """, nativeQuery = true)
    boolean isReferencedAnywhere(@Param("userId") Long userId);
}
