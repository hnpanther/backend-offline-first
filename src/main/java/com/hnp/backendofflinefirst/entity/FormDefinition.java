package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;

/**
 * An ADMIN-authored ad-hoc form definition (carrier 3). Fields live in {@link FormField};
 * instances live in {@link FormSubmission}. Not a log-sheet template.
 */
@Data
@Entity
@Table(name = "form_definitions")
public class FormDefinition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "code", nullable = false, length = 100)
    private String code;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description", length = 2000)
    private String description;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;

    @Column(name = "created_by_user_id")
    private Long createdByUserId;

    /**
     * Which fields of this form raise a maintenance need (V58); null when it raises none. Parsed
     * and validated by {@link com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping}.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "maintenance_need_mapping", columnDefinition = "jsonb")
    private Map<String, Object> maintenanceNeedMapping;

    /**
     * {@code NONE} / {@code OPTIONAL} / {@code REQUIRED} (V74); read through
     * {@link com.hnp.backendofflinefirst.domain.FormApprovalPolicy}. Frozen onto each filing at
     * final submit.
     */
    @Column(name = "approval_policy", nullable = false, length = 16)
    private String approvalPolicy = "OPTIONAL";

    /**
     * How an approved filing is looked up by number (V74); null when it is not. Parsed and
     * validated by {@link com.hnp.backendofflinefirst.domain.FormVerificationProfile}.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "verification_profile", columnDefinition = "jsonb")
    private Map<String, Object> verificationProfile;

    /** V76: false = filed from the panel only; the mobile API refuses a new filing of this form. */
    @Column(name = "tablet_filing_allowed", nullable = false)
    private boolean tabletFilingAllowed = true;

    /** V92: the key of the unit field whose unit may see the filing as well; null when none does. Read at submit. */
    @Column(name = "follow_up_unit_field", length = 255)
    private String followUpUnitField;

    /** V76: whether the filer (or last editor) of a {@code REQUIRED} filing may approve it. */
    @Column(name = "approval_by_filer_allowed", nullable = false)
    private boolean approvalByFilerAllowed = true;
}
