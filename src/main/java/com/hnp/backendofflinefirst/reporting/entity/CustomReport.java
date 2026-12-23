package com.hnp.backendofflinefirst.reporting.entity;

import com.hnp.backendofflinefirst.reporting.domain.ReportState;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.LinkedHashMap;
import java.util.Map;

/** A report an administrator wrote in SQL (V78). Its statement lives in its versions. */
@Entity
@Table(name = "custom_reports")
@Data
public class CustomReport {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "title", nullable = false)
    private String title;
    @Column(name = "description")
    private String description;
    @Column(name = "category")
    private String category;
    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false)
    private ReportState state = ReportState.DRAFT;
    /** Every reader gets the plant-wide rows. Off by default: a reader sees only their own units. */
    @Column(name = "all_units", nullable = false)
    private boolean allUnits;
    @Column(name = "published_version_id")
    private Long publishedVersionId;
    /** «view.column» to its type, for every column the published statement names, as the author saw it. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "published_columns", nullable = false)
    private Map<String, String> publishedColumns = new LinkedHashMap<>();
    /** What the last check against the current views found, or null. */
    @Column(name = "review_note")
    private String reviewNote;
    /** The published statement no longer runs; readers are told so instead of being given a database error. */
    @Column(name = "review_blocking", nullable = false)
    private boolean reviewBlocking;
    @Column(name = "created_by_user_id")
    private Long createdByUserId;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
