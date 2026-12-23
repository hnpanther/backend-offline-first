package com.hnp.backendofflinefirst.reporting.entity;

import com.hnp.backendofflinefirst.reporting.domain.ReportChart;
import com.hnp.backendofflinefirst.reporting.domain.ReportParameter;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** One saved statement of a report with its filters; never changed after it is written. */
@Entity
@Table(name = "custom_report_versions")
@Data
public class CustomReportVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "report_id", nullable = false, updatable = false)
    private Long reportId;
    @Column(name = "version_no", nullable = false, updatable = false)
    private Integer versionNo;
    @Column(name = "query_text", nullable = false, updatable = false)
    private String queryText;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "parameters", nullable = false, updatable = false)
    private List<ReportParameter> parameters;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "chart", updatable = false)
    private ReportChart chart;
    @Column(name = "created_by_user_id")
    private Long createdByUserId;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
}
