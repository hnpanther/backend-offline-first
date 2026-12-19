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

import java.util.List;
import java.util.Map;

/**
 * What a verifier recorded against a valid filing (V74) — «استفاده شد», «شروع کار» — at server
 * time. The label is copied from the profile at the moment of recording, so renaming an action
 * later does not rewrite what was recorded. Since V75 a use also keeps the values filled at its
 * stage and a copy of the fields they answer.
 */
@Data
@Entity
@Table(name = "form_verification_uses")
public class FormVerificationUse {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "form_submission_id", nullable = false)
    private Long formSubmissionId;

    @Column(name = "check_id")
    private Long checkId;

    @Column(name = "used_by_user_id", nullable = false)
    private Long usedByUserId;

    @Column(name = "used_by_name", nullable = false)
    private String usedByName;

    @Column(name = "used_at", nullable = false)
    private Long usedAt;

    @Column(name = "action_label", nullable = false, length = 100)
    private String actionLabel;

    @Column(name = "note", length = 1000)
    private String note;

    @Column(name = "client_action_id", nullable = false, length = 100)
    private String clientActionId;

    /** The stage's values, normalised by {@code VerificationStage.normalise}; null for none (V75). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "stage_values", columnDefinition = "jsonb")
    private Map<String, Object> stageValues;

    /** The stage's fields as they were when this use was recorded: key, label, type (V75). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "stage_fields", columnDefinition = "jsonb")
    private List<Map<String, Object>> stageFields;
}
