package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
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
 * A button on a record's page (V71 a maintenance need; V89 a filing, a round, one asset of a round, an
 * asset) — «صدور درخواست کار», «درخواست کالا» — and what pressing it sends to its target system. The
 * JSON columns are read and validated whole by {@code OutboundActionDefinition}; nothing queries
 * inside them. The roles that see it are {@code outbound_action_roles}, unless {@code allRoles}.
 */
@Entity
@Table(name = "outbound_actions")
@Data
public class OutboundAction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    /** The kind of record it stands on. Chosen once: a request's record would stop fitting it. */
    @Enumerated(EnumType.STRING)
    @Column(name = "subject", nullable = false, length = 30, updatable = false)
    private OutboundSubjectType subject = OutboundSubjectType.MAINTENANCE_NEED;

    /** The form whose filings show it; only, and always, for {@code FORM_SUBMISSION}. */
    @Column(name = "form_definition_id")
    private Long formDefinitionId;

    @Column(name = "on_panel", nullable = false)
    private boolean onPanel = true;

    @Column(name = "on_tablet", nullable = false)
    private boolean onTablet;

    /** Whoever holds the press permission sees it; false: only the roles chosen for it. */
    @Column(name = "all_roles", nullable = false)
    private boolean allRoles;

    /** Keys of the record's own answers the standard envelope carries; empty sends none. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sent_fields", nullable = false)
    private String sentFields = "[]";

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
