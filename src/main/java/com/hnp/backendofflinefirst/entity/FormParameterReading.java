package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * One accepted answer of one class parameter on an asset-parameter form line.
 *
 * <p>A draft is not a sample. {@code active} is false after a void or a reopen, so the row
 * still says which pair to re-judge while dropping out of the history those judgements read.
 */
@Entity
@Table(name = "form_parameter_readings")
@Data
public class FormParameterReading {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "form_submission_id", nullable = false)
    private Long formSubmissionId;

    @Column(name = "asset_id", nullable = false)
    private Long assetId;

    @Column(name = "asset_name")
    private String assetName;

    @Column(name = "field_definition_id", nullable = false)
    private Long fieldDefinitionId;

    @Column(name = "field_key", nullable = false)
    private String fieldKey;

    @Column(name = "field_label")
    private String fieldLabel;

    @Column(name = "field_unit", length = 100)
    private String fieldUnit;

    @Column(name = "data_type", nullable = false, length = 30)
    private String dataType;

    @Column(name = "value_text", length = 1000)
    private String valueText;

    @Column(name = "numeric_value")
    private Double numericValue;

    @Column(name = "severity", nullable = false, length = 20)
    private String severity;

    /**
     * Why this sample breached, when it did. Null on a clean sample and on a sample stored
     * before the cause was stamped.
     */
    @Column(name = "breach_cause", length = 40)
    private String breachCause;

    @Column(name = "read_at", nullable = false)
    private Long readAt;

    @Column(name = "operational_unit_id")
    private Long operationalUnitId;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private boolean superseded;
}
