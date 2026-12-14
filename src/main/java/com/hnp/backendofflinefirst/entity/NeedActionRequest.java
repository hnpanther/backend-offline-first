package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.NeedActionRequestState;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.UUID;

/**
 * One press of an outbound action on a maintenance need (V71), and its delivery. The body is built
 * at the press and sent verbatim on every attempt and every «ارسال دوباره», under the same id, so
 * a target that already acted on it recognises it.
 */
@Entity
@Table(name = "need_action_requests")
@Data
public class NeedActionRequest {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "action_id")
    private Long actionId;

    @Column(name = "action_label", nullable = false, length = 100)
    private String actionLabel;

    @Column(name = "target_id")
    private Long targetId;

    @Column(name = "target_name", nullable = false, length = 100)
    private String targetName;

    @Column(name = "need_id", nullable = false)
    private Long needId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 20)
    private NeedActionRequestState state;

    @Column(name = "exclusive", nullable = false)
    private boolean exclusive;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "answers", nullable = false)
    private String answers;

    @ToString.Exclude
    @Column(name = "body", nullable = false)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(name = "body_shape", nullable = false, length = 10)
    private OutboundBodyShape bodyShape;

    @Column(name = "mapping_version", nullable = false)
    private int mappingVersion;

    @Column(name = "requested_by_user_id", nullable = false)
    private Long requestedByUserId;

    @Column(name = "requested_at", nullable = false)
    private Long requestedAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Long nextAttemptAt;

    @Column(name = "last_attempt_at")
    private Long lastAttemptAt;

    @Column(name = "last_status_code")
    private Integer lastStatusCode;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "external_id", length = 100)
    private String externalId;

    @Column(name = "external_url", length = 500)
    private String externalUrl;

    @Column(name = "external_message", length = 500)
    private String externalMessage;

    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
