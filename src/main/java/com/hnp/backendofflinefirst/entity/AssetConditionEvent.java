package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.AssetConditionState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/** Append-only history of an asset's condition (V58): suggestions, reviews and cleared reviews. */
@Entity
@Table(name = "asset_condition_events")
@Data
public class AssetConditionEvent {

    public static final String SUGGESTED = "SUGGESTED";
    public static final String REVIEWED = "REVIEWED";
    public static final String REVIEW_CLEARED = "REVIEW_CLEARED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "asset_id", nullable = false)
    private Long assetId;

    @Column(name = "event_type", nullable = false, length = 16)
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_before", length = 16)
    private AssetConditionState stateBefore;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_after", length = 16)
    private AssetConditionState stateAfter;

    @Column(name = "note", length = 1000)
    private String note;

    @Column(name = "actor_user_id")
    private Long actorUserId;

    @Column(name = "occurred_at", nullable = false)
    private Long occurredAt;
}
