package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A button on a maintenance need's page (V71) — «صدور درخواست کار», «درخواست کالا» — and what
 * pressing it sends to its target system. The four JSON columns are read and validated whole by
 * {@code OutboundActionDefinition}; nothing queries inside them.
 */
@Entity
@Table(name = "outbound_actions")
@Data
public class OutboundAction {

    public static final String SUBJECT_MAINTENANCE_NEED = "MAINTENANCE_NEED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    @Column(name = "subject", nullable = false, length = 30)
    private String subject = SUBJECT_MAINTENANCE_NEED;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "filters", nullable = false)
    private String filters = "{}";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "questions", nullable = false)
    private String questions = "[]";

    @Column(name = "one_open", nullable = false)
    private boolean oneOpen = true;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "body_shape", nullable = false, length = 10)
    private OutboundBodyShape bodyShape = OutboundBodyShape.STANDARD;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "body_mapping")
    private String bodyMapping;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "answer_mapping")
    private String answerMapping;

    @Column(name = "answer_max_bytes", nullable = false)
    private int answerMaxBytes = 4096;

    /** Moved by every edit of the body; a request records the version it was built with. */
    @Column(name = "mapping_version", nullable = false)
    private int mappingVersion = 1;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "created_by_user_id")
    private Long createdByUserId;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
