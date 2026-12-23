package com.hnp.backendofflinefirst.reporting.service;

import com.hnp.backendofflinefirst.reporting.ReportingProperties;
import com.hnp.backendofflinefirst.reporting.domain.ParameterType;
import com.hnp.backendofflinefirst.reporting.domain.ReportChart;
import com.hnp.backendofflinefirst.reporting.domain.ReportParameter;
import com.hnp.backendofflinefirst.reporting.domain.ReportState;
import com.hnp.backendofflinefirst.reporting.entity.CustomReport;
import com.hnp.backendofflinefirst.reporting.entity.CustomReportVersion;
import com.hnp.backendofflinefirst.reporting.query.ReportResult;
import com.hnp.backendofflinefirst.reporting.query.ReportRunException;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner.Bound;
import com.hnp.backendofflinefirst.reporting.query.ReportScope;
import com.hnp.backendofflinefirst.reporting.query.ReportSql;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportRepository;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportVersionRepository;
import com.hnp.backendofflinefirst.reporting.schema.ReportSchemaService;
import com.hnp.backendofflinefirst.reporting.service.ReportRunLog.Purpose;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The author's side: write, test, keep versions, publish, and say who may read. */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty("app.sql-reports.enabled")
public class ReportBuilderService {

    private static final int MAX_PARAMETERS = 20;
    private static final int TEST_ROWS = 50;

    private final CustomReportRepository reports;
    private final CustomReportVersionRepository versions;
    private final ReportRunner runner;
    private final ReportSchemaService schema;
    private final ReportPicker picker;
    private final ReportFilters filters;
    private final ReportReadService reader;
    private final ReportingProperties properties;

    public record Draft(String title, String description, String category, String queryText, List<ReportParameter> parameters, ReportChart chart) {
    }

    /** @param unitId test as somebody of this unit; null tests over the whole plant */
    public record Test(String queryText, List<ReportParameter> parameters, Map<String, String> values, Long unitId) {
    }

    public List<CustomReport> all() {
        return reports.findAllByOrderByCategoryAscTitleAsc();
    }

    public CustomReport require(Long id) {
        return reports.findById(id).orElseThrow(() -> new IllegalArgumentException("Report not found."));
    }

    public List<CustomReportVersion> versionsOf(Long id) {
        return versions.findByReportIdOrderByVersionNoDesc(id);
    }

    public Set<Long> rolesOf(Long id) {
        return new HashSet<>(reports.roleIds(id));
    }

    /** Runs what is on the author's screen, saved or not. The author sees the database's words and where. */
    public ReportResult test(Test test) {
        List<ReportParameter> parameters = checked(test.queryText(), test.parameters());
        ReportScope scope = test.unitId() == null ? ReportScope.ALL : new ReportScope(false, Set.of(test.unitId()));
        Map<String, String> filled = filters.filled(parameters, test.values(), true);
        return reader.logged(null, null, null, Purpose.TEST, scope, filters.shown(parameters, filled, Map.of()),
                () -> runner.run(test.queryText(), filters.bind(parameters, filled), scope, TEST_ROWS, properties.getTimeoutSeconds()));
    }

    /** The choices of a filter while its report is still being written: the author sees every unit's. */
    public List<ReportPicker.Choice> choices(ParameterType type, String text) {
        return picker.search(type, text, ReportScope.ALL);
    }

    @Transactional
    public CustomReport create(Draft draft) {
        CustomReport report = new CustomReport();
        report.setCreatedByUserId(SecurityUtils.currentUserId());
        report.setCreatedAt(System.currentTimeMillis());
        describe(report, draft);
        report = reports.saveAndFlush(report);
        addVersion(report, draft);
        return report;
    }

    /** Saves the words at once and the statement as a new version; what readers see changes only by publishing. */
    @Transactional
    public CustomReport save(Long id, Draft draft) {
        CustomReport report = locked(id);
        describe(report, draft);
        CustomReportVersion newest = versions.findFirstByReportIdOrderByVersionNoDesc(id).orElseThrow();
        if (!newest.getQueryText().equals(draft.queryText()) || !newest.getParameters().equals(draft.parameters())
                || !java.util.Objects.equals(newest.getChart(), draft.chart())) {
            addVersion(report, draft);
        }
        return reports.save(report);
    }

    /** Publishes one version — the newest, or an earlier one to go back to — after the database has accepted it. */
    @Transactional
    public void publish(Long id, Long versionId) {
        CustomReport report = locked(id);
        CustomReportVersion version = versions.findById(versionId).filter(one -> one.getReportId().equals(id))
                .orElseThrow(() -> new IllegalArgumentException("Report not found."));
        try {
            runner.check(version.getQueryText(), empty(version.getParameters()));
        } catch (ReportRunException e) {
            throw new IllegalArgumentException("این نسخه اجرا نمی‌شود و منتشر نشد: " + (e.getDetail() == null ? e.getMessage() : e.getDetail()));
        }
        report.setPublishedVersionId(versionId);
        report.setPublishedColumns(schema.columnsOf(ReportSql.parse(version.getQueryText())));
        report.setState(ReportState.PUBLISHED);
        report.setReviewNote(null);
        report.setReviewBlocking(false);
        report.setUpdatedAt(System.currentTimeMillis());
        reports.save(report);
    }

    @Transactional
    public void withdraw(Long id) {
        CustomReport report = locked(id);
        report.setState(ReportState.WITHDRAWN);
        report.setUpdatedAt(System.currentTimeMillis());
        reports.save(report);
    }

    /** Who may read it, and whether every reader gets the whole plant. */
    @Transactional
    public void share(Long id, List<Long> roleIds, boolean allUnits) {
        CustomReport report = locked(id);
        report.setAllUnits(allUnits);
        report.setUpdatedAt(System.currentTimeMillis());
        reports.save(report);
        reports.removeRoles(id);
        if (roleIds != null && !roleIds.isEmpty()) {
            reports.addRoles(id, roleIds);
        }
    }

    /** Only a report nobody reads any more; its runs stay in the log under its title. */
    @Transactional
    public void delete(Long id) {
        CustomReport report = locked(id);
        if (report.getState() == ReportState.PUBLISHED) {
            throw new IllegalArgumentException("Withdraw the report before deleting it.");
        }
        report.setPublishedVersionId(null);
        reports.saveAndFlush(report);
        reports.delete(report);
    }

    // ------------------------------------------------------------------

    static Map<String, Bound> empty(List<ReportParameter> parameters) {
        Map<String, Bound> none = new LinkedHashMap<>();
        for (ReportParameter parameter : parameters) {
            none.put(parameter.name(), new Bound(parameter.type().sqlType(), null));
            if (parameter.type() == ParameterType.UNIT) {
                none.put(parameter.name() + "_ids", new Bound("bigint[]", null));
            }
        }
        none.put(ReportFilters.CURRENT_USER, new Bound("bigint", null));
        return none;
    }

    private CustomReport locked(Long id) {
        return reports.findForUpdate(id).orElseThrow(() -> new IllegalArgumentException("Report not found."));
    }

    private void describe(CustomReport report, Draft draft) {
        String title = draft.title() == null ? "" : draft.title().trim();
        if (title.isEmpty() || title.length() > 150) {
            throw new IllegalArgumentException("عنوان گزارش را بنویسید؛ حداکثر ۱۵۰ نویسه.");
        }
        if (reports.existsByTitleIgnoreCaseAndIdNot(title, report.getId() == null ? -1L : report.getId())) {
            throw new IllegalArgumentException("گزارش دیگری با همین عنوان هست.");
        }
        report.setTitle(title);
        report.setDescription(short_(draft.description(), 1000, "توضیح"));
        report.setCategory(short_(draft.category(), 80, "دسته"));
        report.setUpdatedAt(System.currentTimeMillis());
    }

    private static String short_(String text, int longest, String name) {
        if (text == null || text.isBlank()) {
            return null;
        }
        if (text.trim().length() > longest) {
            throw new IllegalArgumentException(name + " حداکثر " + longest + " نویسه است.");
        }
        return text.trim();
    }

    private void addVersion(CustomReport report, Draft draft) {
        CustomReportVersion version = new CustomReportVersion();
        version.setReportId(report.getId());
        version.setVersionNo(versions.findFirstByReportIdOrderByVersionNoDesc(report.getId()).map(CustomReportVersion::getVersionNo).orElse(0) + 1);
        version.setQueryText(draft.queryText());
        version.setParameters(checked(draft.queryText(), draft.parameters()));
        version.setChart(draft.chart());
        version.setCreatedByUserId(SecurityUtils.currentUserId());
        version.setCreatedAt(System.currentTimeMillis());
        versions.save(version);
    }

    /** The statement and its filters agree: each name used is defined once, each filter is used. */
    private static List<ReportParameter> checked(String text, List<ReportParameter> given) {
        List<ReportParameter> parameters = given == null ? List.of() : given;
        ReportSql sql = ReportSql.parse(text);
        if (parameters.size() > MAX_PARAMETERS) {
            throw new IllegalArgumentException("یک گزارش حداکثر " + MAX_PARAMETERS + " فیلتر می‌پذیرد.");
        }
        Set<String> names = new HashSet<>();
        List<String> problems = new ArrayList<>();
        for (ReportParameter parameter : parameters) {
            if (parameter.name() == null || !parameter.name().matches("[a-z_][a-z0-9_]{0,39}") || parameter.type() == null) {
                problems.add("نام یا نوع یکی از فیلترها درست نیست.");
            } else if (!names.add(parameter.name()) || ReportFilters.CURRENT_USER.equals(parameter.name())) {
                problems.add("فیلتر «:" + parameter.name() + "» تکراری است.");
            } else if (parameter.label() == null || parameter.label().isBlank() || parameter.label().length() > 80) {
                problems.add("برای فیلتر «:" + parameter.name() + "» عنوانی حداکثر ۸۰ نویسه بنویسید.");
            } else if (parameter.type() == ParameterType.CHOICE && parameter.options().stream().allMatch(String::isBlank)) {
                problems.add("گزینه‌های فیلتر «" + parameter.label() + "» را بنویسید.");
            } else if (!sql.parameterNames().contains(parameter.name())
                    && !(parameter.type() == ParameterType.UNIT && sql.parameterNames().contains(parameter.name() + "_ids"))) {
                problems.add("فیلتر «" + parameter.label() + "» در متن گزارش استفاده نشده است.");
            }
        }
        for (String name : sql.orderedParameterNames()) {
            if (!names.contains(name) && !ReportFilters.provided(name, parameters)) {
                problems.add("فیلتر «:" + name + "» در متن هست ولی تعریف نشده است.");
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("\n", problems));
        }
        return List.copyOf(parameters);
    }
}
