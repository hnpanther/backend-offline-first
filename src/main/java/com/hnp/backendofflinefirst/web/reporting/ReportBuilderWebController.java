package com.hnp.backendofflinefirst.web.reporting;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.reporting.domain.ParameterType;
import com.hnp.backendofflinefirst.reporting.domain.ReportChart;
import com.hnp.backendofflinefirst.reporting.domain.ReportParameter;
import com.hnp.backendofflinefirst.reporting.entity.CustomReport;
import com.hnp.backendofflinefirst.reporting.entity.CustomReportVersion;
import com.hnp.backendofflinefirst.reporting.query.ReportResult;
import com.hnp.backendofflinefirst.reporting.query.ReportRunException;
import com.hnp.backendofflinefirst.reporting.schema.ReportSchemaService;
import com.hnp.backendofflinefirst.reporting.schema.ReportView;
import com.hnp.backendofflinefirst.reporting.service.ReportBuilderService;
import com.hnp.backendofflinefirst.reporting.service.ReportRunLog;
import com.hnp.backendofflinefirst.reporting.service.ReportSamples;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.security.PermissionCodes;
import com.hnp.backendofflinefirst.service.RoleService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.web.support.JsonForScript;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** «ساخت گزارش»: the author's pages. The authority is the administrator's alone unless granted on. */
@Controller
@RequiredArgsConstructor
@RequestMapping("/report-builder")
@ConditionalOnProperty("app.sql-reports.enabled")
public class ReportBuilderWebController {

    private static final String READ = "hasAuthority('GET:/report-builder')";
    private static final String WRITE = "hasAuthority('POST:/report-builder')";
    private static final int RUNS_SHOWN = 200;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ReportBuilderService builder;
    private final ReportSchemaService schema;
    private final ReportRunLog runLog;
    private final ReportSamples samples;
    private final RoleService roles;
    private final OperationalUnitRepository units;
    private final ListExportSupport exportSupport;

    @GetMapping
    @PreAuthorize(READ)
    public String list(Model model) {
        List<CustomReport> reports = builder.all();
        model.addAttribute("activePage", "report-builder");
        model.addAttribute("reports", reports);
        model.addAttribute("roleNames", reports.stream().collect(Collectors.toMap(CustomReport::getId, report -> roleNames(report.getId()))));
        model.addAttribute("samples", samples.all());
        String problem = null;
        try {
            schema.ensureCurrent();
            if (!schema.failures().isEmpty()) {
                problem = "این نماها ساخته نشدند: " + String.join("، ", schema.failures().keySet());
            }
        } catch (RuntimeException e) {
            problem = "نماهای گزارش آماده نیستند. نقش پایگاه داده را با deploy/postgres/report-role.sql بسازید و گذرواژهٔ آن را در تنظیمات بگذارید. پیام پایگاه داده: " + e.getMessage();
        }
        model.addAttribute("schemaProblem", problem);
        return "report-builder";
    }

    @GetMapping("/export")
    @PreAuthorize(READ)
    public void export(HttpServletResponse response) throws IOException {
        exportSupport.write(response, "report-builder-export.xlsx", "reports", new String[]{"شناسه", "عنوان", "دسته", "وضعیت", "محدوده", "نقش‌ها", "آخرین تغییر", "نیازمند بررسی"},
                ListExportSupport.rows(exportSupport.capped(builder.all()), (CustomReport report) -> new Object[]{report.getId(), report.getTitle(), report.getCategory(),
                        report.getState().labelFa(), report.isAllUnits() ? "همهٔ واحدها" : "واحدهای هر کاربر", roleNames(report.getId()), exportSupport.date(report.getUpdatedAt()), report.getReviewNote()}));
    }

    @GetMapping("/new")
    @PreAuthorize(WRITE)
    public String create(@RequestParam(required = false) String sample, Model model) {
        ReportSamples.Sample start = samples.find(sample);
        return editor(model, null, start == null ? null : version(start), List.of(), start);
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public String edit(@PathVariable Long id, @RequestParam(required = false) Long version, Model model) {
        List<CustomReportVersion> versions = builder.versionsOf(id);
        CustomReportVersion shown = versions.stream().filter(one -> one.getId().equals(version)).findFirst().orElse(versions.getFirst());
        return editor(model, builder.require(id), shown, versions, null);
    }

    @PostMapping
    @PreAuthorize(WRITE)
    public String saveNew(ReportForm form, RedirectAttributes ra, Model model) {
        try {
            CustomReport report = builder.create(form.toDraft());
            ra.addFlashAttribute("successMessage", "گزارش ذخیره شد. برای دیده‌شدن، دسترسی بدهید و منتشرش کنید.");
            return "redirect:/report-builder/" + report.getId();
        } catch (IllegalArgumentException e) {
            return again(null, form, e, model);
        }
    }

    @PostMapping("/{id}")
    @PreAuthorize(WRITE)
    public String save(@PathVariable Long id, ReportForm form, RedirectAttributes ra, Model model) {
        try {
            builder.save(id, form.toDraft());
            ra.addFlashAttribute("successMessage", "ذخیره شد. کاربران تا انتشار نسخهٔ تازه همان نسخهٔ قبلی را می‌بینند.");
            return "redirect:/report-builder/" + id;
        } catch (IllegalArgumentException e) {
            return again(id, form, e, model);
        }
    }

    /** What the author typed comes back with the reason; a lost page of SQL is not a validation message. */
    private String again(Long id, ReportForm form, IllegalArgumentException e, Model model) {
        CustomReportVersion typed = new CustomReportVersion();
        typed.setQueryText(form.queryText());
        try {
            typed.setParameters(form.toDraft().parameters());
            typed.setChart(form.toDraft().chart());
        } catch (IllegalArgumentException unreadable) {
            typed.setParameters(List.of());
        }
        String page = editor(model, id == null ? null : builder.require(id), typed, id == null ? List.of() : builder.versionsOf(id), null);
        model.addAttribute("typed", form);
        model.addAttribute("reportError", ErrorTranslator.toFa(e.getMessage()));
        return page;
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize(WRITE)
    public String publish(@PathVariable Long id, @RequestParam Long versionId, RedirectAttributes ra) {
        builder.publish(id, versionId);
        ra.addFlashAttribute("successMessage", "گزارش منتشر شد.");
        return "redirect:/report-builder/" + id;
    }

    @PostMapping("/{id}/withdraw")
    @PreAuthorize(WRITE)
    public String withdraw(@PathVariable Long id, RedirectAttributes ra) {
        builder.withdraw(id);
        ra.addFlashAttribute("successMessage", "گزارش جمع شد و کاربران دیگر آن را نمی‌بینند.");
        return "redirect:/report-builder/" + id;
    }

    @PostMapping("/{id}/share")
    @PreAuthorize(WRITE)
    public String share(@PathVariable Long id, @RequestParam(required = false) List<Long> roleIds,
                        @RequestParam(defaultValue = "false") boolean allUnits, RedirectAttributes ra) {
        builder.share(id, roleIds, allUnits);
        ra.addFlashAttribute("successMessage", "دسترسی گزارش ذخیره شد.");
        return "redirect:/report-builder/" + id;
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize(WRITE)
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        builder.delete(id);
        ra.addFlashAttribute("successMessage", "گزارش حذف شد.");
        return "redirect:/report-builder";
    }

    // ------------------------------------------------------------------ test

    public record TestRequest(String queryText, List<ReportParameter> parameters, Map<String, String> values, Long unitId) {
    }

    /** Always 200 with either the rows or the reason: the page shows both in the same place. */
    @PostMapping(value = "/test", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(WRITE)
    @ResponseBody
    public Map<String, Object> test(@RequestBody TestRequest request) {
        Map<String, Object> answer = new LinkedHashMap<>();
        try {
            ReportResult result = builder.test(new ReportBuilderService.Test(request.queryText(), request.parameters(),
                    request.values() == null ? Map.of() : request.values(), request.unitId()));
            answer.put("columns", result.columns());
            answer.put("numeric", result.numeric());
            answer.put("rows", CustomReportWebController.texts(result));
            answer.put("more", result.more());
            answer.put("millis", result.millis());
        } catch (ReportRunException e) {
            answer.put("error", e.getDetail() == null ? e.getMessage() : e.getDetail());
            answer.put("position", e.getPosition());
        } catch (IllegalArgumentException e) {
            answer.put("error", ErrorTranslator.toFa(e.getMessage()));
            answer.put("position", -1);
        }
        return answer;
    }

    /** Values for a test, picked by name; the shape the panel's remote pickers read. */
    @GetMapping("/choices/{type}")
    @PreAuthorize(WRITE)
    @ResponseBody
    public List<Map<String, String>> choices(@PathVariable ParameterType type, @RequestParam(defaultValue = "") String q) {
        return builder.choices(type, q).stream().map(choice -> Map.of("value", choice.id(), "label", choice.name())).toList();
    }

    // ------------------------------------------------------------------ runs

    @GetMapping("/runs")
    @PreAuthorize(READ)
    public String runs(@RequestParam(required = false) Long reportId, Model model) {
        model.addAttribute("activePage", "report-builder");
        model.addAttribute("runs", runLog.latest(reportId, RUNS_SHOWN));
        model.addAttribute("reportId", reportId);
        model.addAttribute("shownLimit", RUNS_SHOWN);
        return "report-runs";
    }

    @GetMapping("/runs/export")
    @PreAuthorize(READ)
    public void exportRuns(@RequestParam(required = false) Long reportId, HttpServletResponse response) throws IOException {
        exportSupport.write(response, "report-runs-export.xlsx", "runs", new String[]{"شناسه", "گزارش", "کاربر", "زمان", "نوع", "محدوده", "فیلترها", "تعداد ردیف", "مدت · میلی‌ثانیه", "نتیجه", "خطا"},
                ListExportSupport.rows(runLog.latest(reportId, exportSupport.limit()), run -> new Object[]{run.id(), run.reportTitle(), run.username(), exportSupport.date(run.startedAt()),
                        run.purposeLabel(), run.allUnits() ? "همهٔ واحدها" : run.unitCount() + " واحد", run.filters(), run.rowCount(), run.durationMs(), run.outcomeLabel(), run.error()}));
    }

    // ------------------------------------------------------------------

    /** The editor's form; the filters and the chart arrive as the JSON the page's script keeps. */
    public record ReportForm(String title, String description, String category, String queryText, String parametersJson, String chartJson) {
        ReportBuilderService.Draft toDraft() {
            try {
                List<ReportParameter> parameters = parametersJson == null || parametersJson.isBlank() ? List.of()
                        : JSON.readValue(parametersJson, new TypeReference<List<ReportParameter>>() {
                        });
                ReportChart chart = chartJson == null || chartJson.isBlank() ? null : JSON.readValue(chartJson, ReportChart.class);
                return new ReportBuilderService.Draft(title, description, category, queryText == null ? "" : queryText.replace("\r\n", "\n"), parameters, chart);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("The report filters could not be read.");
            }
        }
    }

    private String editor(Model model, CustomReport report, CustomReportVersion version, List<CustomReportVersion> versions, ReportSamples.Sample sample) {
        model.addAttribute("activePage", "report-builder");
        model.addAttribute("report", report);
        model.addAttribute("version", version);
        model.addAttribute("versions", versions);
        model.addAttribute("sample", sample);
        model.addAttribute("roles", roles.findAllRoles());
        model.addAttribute("rolesWithPage", roles.rolesWithPermission(PermissionCodes.GET_CUSTOM_REPORTS));
        model.addAttribute("roleIds", report == null ? java.util.Set.of() : builder.rolesOf(report.getId()));
        model.addAttribute("units", units.findAll(Sort.by("name")));
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("parameters", version == null ? List.of() : version.getParameters());
        page.put("chart", version == null ? null : version.getChart());
        page.put("types", java.util.Arrays.stream(ParameterType.values()).map(type -> Map.of("code", type.name(), "label", type.labelFa(), "picked", type.picked())).toList());
        List<ReportView> views = new ArrayList<>();
        try {
            views.addAll(schema.views());
        } catch (RuntimeException e) {
            model.addAttribute("schemaProblem", "فهرست جدول‌ها آماده نیست: " + e.getMessage());
        }
        page.put("views", views.stream().map(view -> Map.of("name", view.name(), "group", view.group(), "title", view.title(), "rowIs", view.rowIs(),
                "columns", view.columns().stream().map(column -> List.of(column.name(), column.label(), column.type().labelFa())).toList())).toList());
        model.addAttribute("editorDataJson", JsonForScript.write(page));
        return "report-editor";
    }

    private static CustomReportVersion version(ReportSamples.Sample sample) {
        CustomReportVersion version = new CustomReportVersion();
        version.setQueryText(sample.sql());
        version.setParameters(sample.parameters());
        version.setChart(sample.chart());
        return version;
    }

    private String roleNames(Long reportId) {
        var ids = builder.rolesOf(reportId);
        return roles.findAllRoles().stream().filter(role -> ids.contains(role.getId())).map(role -> role.getName()).collect(Collectors.joining("، "));
    }
}
