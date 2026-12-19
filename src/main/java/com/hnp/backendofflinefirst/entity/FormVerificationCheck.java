package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * One lookup of a number (V74): who, when, how and the verdict. The text typed or scanned is never
 * kept — an unknown number may be anything. {@code verdict} may be {@code OUT_OF_SCOPE}, which the
 * caller was told as {@code NOT_FOUND}.
 */
@Data
@Entity
@Table(name = "form_verification_checks")
public class FormVerificationCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "checked_at", nullable = false)
    private Long checkedAt;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "method", nullable = false, length = 16)
    private String method;

    @Column(name = "verdict", nullable = false, length = 20)
    private String verdict;

    @Column(name = "form_definition_id")
    private Long formDefinitionId;

    @Column(name = "form_submission_id")
    private Long formSubmissionId;
}
