package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.OutboundRequestState;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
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
 * One press of an outbound action on one record (V71, V89), and its delivery. The body is built
 * at the press and sent verbatim on every attempt and every «ارسال دوباره», under the same id, so
 * a target that already acted on it recognises it.
 */
@Entity
@Table(name = "outbound_requests")
@Data
public class OutboundRequest {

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

    /** Scheme, host and port this request was made for (V90); it is never sent to another one by itself. */
    @Column(name = "destination", length = 300)
    private String destination;

    @Enumerated(EnumType.STRING)
    @Column(name = "subject", nullable = false, length = 30, updatable = false)
    private OutboundSubjectType subject;

    /** The record, in the column of its kind; the database holds the pairing (ck_outbound_requests_record). */
    @Column(name = "need_id")
    private Long needId;

    @Column(name = "form_submission_id")
    private Long formSubmissionId;

    /** The round; also set for one asset of a round. */
    @Column(name = "log_sheet_id")
    private Long logSheetId;

    @Column(name = "log_sheet_entry_id")
    private Long logSheetEntryId;

    @Column(name = "asset_id")
    private Long assetId;

    /** Computed by the database from the columns above; set in Java only so a new row can be read back. */
    @Column(name = "record_id", insertable = false, updatable = false)
    private Long recordId;

    /** The request this button made on the same record before this one, if any. */
    @Column(name = "previous_request_id")
    private UUID previousRequestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 10)
    private ActionSource source = ActionSource.WEB;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 20)
    private OutboundRequestState state;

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

    /** How the answer is read, as the button said at the press (V90). Null: the defaults. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "answer_mapping")
    private String answerMapping;

    @Column(name = "answer_max_bytes")
    private Integer answerMaxBytes;

    /** What the record said at the press (V90), for a kind that has {@code ActionSubject.contentDigest}. */
    @Column(name = "content_digest", length = 64)
    private String contentDigest;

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
