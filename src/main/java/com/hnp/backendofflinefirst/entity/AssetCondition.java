package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.AssetConditionState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * The condition of one asset (V58): what the system suggests from live alarms and needs, an
 * engineer's review on top, and the effective value the dashboard counts. An asset without a row
 * is NORMAL by suggestion.
 */
@Entity
@Table(name = "asset_conditions")
@Data
public class AssetCondition {

    @Id
    @Column(name = "asset_id")
    private Long assetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "suggested_state", nullable = false, length = 16)
    private AssetConditionState suggestedState;

    @Column(name = "suggested_reason", length = 500)
    private String suggestedReason;

    @Column(name = "suggested_at", nullable = false)
    private Long suggestedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "reviewed_state", length = 16)
    private AssetConditionState reviewedState;

    @Column(name = "review_note", length = 1000)
    private String reviewNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_basis", length = 16)
    private AssetConditionState reviewBasis;

    @Column(name = "reviewed_at")
    private Long reviewedAt;

    @Column(name = "reviewed_by_user_id")
    private Long reviewedByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "effective_state", nullable = false, length = 16)
    private AssetConditionState effectiveState;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;

    /** A review made against a suggestion the system no longer holds: show it, ask again. */
    public boolean isReviewStale() {
        return reviewedState != null && reviewBasis != null && reviewBasis != suggestedState;
    }
}
