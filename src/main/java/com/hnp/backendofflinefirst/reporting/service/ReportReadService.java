package com.hnp.backendofflinefirst.reporting.service;

import com.hnp.backendofflinefirst.reporting.ReportingProperties;
import com.hnp.backendofflinefirst.reporting.domain.ReportParameter;
import com.hnp.backendofflinefirst.reporting.domain.ReportState;
import com.hnp.backendofflinefirst.reporting.entity.CustomReport;
import com.hnp.backendofflinefirst.reporting.entity.CustomReportVersion;
import com.hnp.backendofflinefirst.reporting.query.ReportResult;
import com.hnp.backendofflinefirst.reporting.query.ReportRunException;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner;
import com.hnp.backendofflinefirst.reporting.query.ReportScope;
import com.hnp.backendofflinefirst.reporting.schema.ReportSchemaService;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportRepository;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportVersionRepository;
import com.hnp.backendofflinefirst.reporting.service.ReportRunLog.Purpose;
import com.hnp.backendofflinefirst.security.PermissionCodes;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A published report for its readers. Three questions, asked on every request: is it published, was
 * one of this person's roles given it, and which units may this run read.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty("app.sql-reports.enabled")
public class ReportReadService {

    private final CustomReportRepository reports;
    private final CustomReportVersionRepository versions;
    private final AssetAccessService access;
    private final AppSettingsService appSettings;
    private final ReportRunner runner;
    private final ReportSchemaService schema;
    private final ReportFilters filters;
    private final ReportPicker picker;
    private final ReportRunLog runLog;
    private final ReportingProperties properties;

    /** @param scope the units this run would read, and the reader is told */
    public record Opened(CustomReport report, CustomReportVersion version, ReportScope scope) {
        public List<ReportParameter> parameters() {
            return version.getParameters();
        }
    }

    /** @param filled the filters as the page shows them, by name */
    public record Outcome(Opened opened, Map<String, String> filled, Map<String, String> pickedLabels, Map<String, String> shown, ReportResult result) {
    }

    public List<CustomReport> available() {
        return reports.findPublishedFor(SecurityUtils.currentUserId());
    }

    /** @throws IllegalArgumentException the same answer for «no such report» and «not yours» */
    public Opened open(Long id) {
        CustomReport report = reports.findById(id).filter(this::readable)
                .orElseThrow(() -> new IllegalArgumentException("Report not found."));
        return new Opened(report, versions.findById(report.getPublishedVersionId()).orElseThrow(), scopeOf(report));
    }

    private boolean readable(CustomReport report) {
        return report.getState() == ReportState.PUBLISHED && SecurityUtils.hasPermission(PermissionCodes.GET_CUSTOM_REPORTS)
                && available().stream().anyMatch(mine -> mine.getId().equals(report.getId()));
    }

    /** The reader's own units, unless the author opened this report to every unit by name. */
    ReportScope scopeOf(CustomReport report) {
        return report.isAllUnits() ? ReportScope.ALL : ReportScope.of(access.visibleUnitIds());
    }

    /** The filters as the page first shows them, with nothing run yet. */
    public Outcome prepare(Opened opened, Map<String, String> chosen, boolean sent) {
        Map<String, String> filled = filters.filled(opened.parameters(), chosen, sent);
        Map<String, String> labels = pickedLabels(opened.parameters(), filled, opened.scope());
        return new Outcome(opened, filled, labels, filters.shown(opened.parameters(), filled, labels), null);
    }

    public Outcome run(Opened opened, Map<String, String> chosen, boolean sent, Purpose purpose) {
        if (opened.report().isReviewBlocking() || !schema.retyped(opened.report().getPublishedColumns()).isEmpty()) {
            throw new IllegalArgumentException("This report is waiting for its author.");
        }
        Outcome prepared = prepare(opened, chosen, sent);
        boolean excel = purpose == Purpose.EXCEL;
        ReportResult result = logged(opened.report().getId(), opened.report().getTitle(), opened.version().getId(), purpose, opened.scope(), prepared.shown(),
                () -> runner.run(opened.version().getQueryText(), filters.bind(opened.parameters(), prepared.filled()), opened.scope(),
                        excel ? appSettings.getExcelExportMaxRows() : properties.getScreenRows(),
                        excel ? properties.getExportTimeoutSeconds() : properties.getTimeoutSeconds()));
        return new Outcome(opened, prepared.filled(), prepared.pickedLabels(), prepared.shown(), result);
    }

    public List<ReportPicker.Choice> choices(Opened opened, String parameter, String text) {
        ReportParameter wanted = opened.parameters().stream().filter(one -> one.name().equals(parameter) && one.type().picked()).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Report not found."));
        return picker.search(wanted.type(), text, opened.scope());
    }

    /** An id the scope does not hold is dropped rather than shown back as a bare number. */
    Map<String, String> pickedLabels(List<ReportParameter> parameters, Map<String, String> filled, ReportScope scope) {
        Map<String, String> labels = new LinkedHashMap<>();
        for (ReportParameter parameter : parameters) {
            String value = filled.get(parameter.name());
            if (!parameter.type().picked() || value == null || value.isBlank()) {
                continue;
            }
            String name = value.matches("\\d{1,18}") ? picker.nameOf(parameter.type(), Long.valueOf(value), scope) : null;
            if (name == null) {
                throw new IllegalArgumentException("مقدار «" + parameter.label() + "» در محدودهٔ این گزارش نیست.");
            }
            labels.put(parameter.name(), name);
        }
        return labels;
    }

    ReportResult logged(Long reportId, String title, Long versionId, Purpose purpose, ReportScope scope, Map<String, String> shown,
                        java.util.function.Supplier<ReportResult> run) {
        long started = System.currentTimeMillis();
        try {
            ReportResult result = run.get();
            runLog.write(reportId, title, versionId, purpose, scope, shown, started, result.rows().size(), "OK", null);
            return result;
        } catch (ReportRunException e) {
            runLog.write(reportId, title, versionId, purpose, scope, shown, started, null, e.getOutcome().name(), e.getDetail());
            throw e;
        }
    }
}
