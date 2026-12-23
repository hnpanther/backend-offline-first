package com.hnp.backendofflinefirst.web.reporting;

import com.hnp.backendofflinefirst.reporting.entity.CustomReport;
import com.hnp.backendofflinefirst.reporting.query.ReportCells;
import com.hnp.backendofflinefirst.reporting.query.ReportResult;
import com.hnp.backendofflinefirst.reporting.query.ReportRunException;
import com.hnp.backendofflinefirst.reporting.service.ReportReadService;
import com.hnp.backendofflinefirst.reporting.service.ReportReadService.Opened;
import com.hnp.backendofflinefirst.reporting.service.ReportReadService.Outcome;
import com.hnp.backendofflinefirst.reporting.service.ReportRunLog.Purpose;
import com.hnp.backendofflinefirst.security.PermissionCodes;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.web.support.JsonForScript;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** «گزارش‌های سفارشی» for the people they were written for. */
@Controller
@RequiredArgsConstructor
@RequestMapping("/custom-reports")
@ConditionalOnProperty("app.sql-reports.enabled")
@PreAuthorize("hasAuthority('GET:/custom-reports')")
public class CustomReportWebController {

    /** A reader's filters travel as {@code f_<name>}, apart from the page's own parameters. */
    private static final String FILTER = "f_";
    private static final int CHART_POINTS = 60;

    private final ReportReadService reports;
    private final ListExportSupport exportSupport;

    @GetMapping
    public String list(Model model) {
        model.addAttribute("activePage", "custom-reports");
        model.addAttribute("reports", reports.available());
        model.addAttribute("author", SecurityUtils.hasPermission(PermissionCodes.GET_REPORT_BUILDER));
        return "custom-reports";
    }

    @GetMapping("/export")
    public void export(HttpServletResponse response) throws IOException {
        exportSupport.write(response, "custom-reports-export.xlsx", "custom-reports", new String[]{"شناسه", "عنوان", "دسته", "توضیح", "محدوده"},
                ListExportSupport.rows(exportSupport.capped(reports.available()), (CustomReport report) -> new Object[]{report.getId(), report.getTitle(),
                        report.getCategory(), report.getDescription(), report.isAllUnits() ? "همهٔ واحدها" : "واحدهای هر کاربر"}));
    }

    @GetMapping("/{id}")
    public String open(@PathVariable Long id, @RequestParam Map<String, String> all, Model model) {
        Opened opened = reports.open(id);
        boolean sent = all.containsKey("run");
        page(opened, model);
        try {
            Outcome outcome = sent || opened.parameters().isEmpty()
                    ? reports.run(opened, chosen(all), sent, Purpose.SCREEN) : reports.prepare(opened, chosen(all), false);
            fill(model, outcome);
        } catch (ReportRunException | IllegalArgumentException e) {
            model.addAttribute("filled", chosen(all));
            model.addAttribute("pickedLabels", Map.of());
            model.addAttribute("reportError", ErrorTranslator.toFa(e.getMessage()));
        }
        return "custom-report";
    }

    @GetMapping("/{id}/export")
    public String excel(@PathVariable Long id, @RequestParam Map<String, String> all, HttpServletResponse response, RedirectAttributes ra) throws IOException {
        Opened opened = reports.open(id);
        try {
            Outcome outcome = reports.run(opened, chosen(all), true, Purpose.EXCEL);
            ReportResult result = outcome.result();
            List<Object[]> rows = new ArrayList<>(result.rows().size());
            for (Object[] row : result.rows()) {
                Object[] cells = new Object[row.length];
                for (int i = 0; i < row.length; i++) {
                    cells[i] = ReportCells.excel(row[i]);
                }
                rows.add(cells);
            }
            if (result.more()) {
                // One row past the ceiling is how the writer knows to say that the file was cut.
                rows.add(new Object[result.columns().size()]);
            }
            exportSupport.write(response, "report-" + id + ".xlsx", "report", result.columns().toArray(String[]::new), rows);
            return null;
        } catch (ReportRunException | IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:" + url(id, "", all);
        }
    }

    @GetMapping("/{id}/print")
    public String print(@PathVariable Long id, @RequestParam Map<String, String> all, Model model, RedirectAttributes ra) {
        Opened opened = reports.open(id);
        try {
            page(opened, model);
            fill(model, reports.run(opened, chosen(all), true, Purpose.PRINT));
            model.addAttribute("backUrl", url(id, "", all));
            model.addAttribute("printedAt", System.currentTimeMillis());
            model.addAttribute("printedBy", SecurityUtils.currentUser().getUser().getFullName());
            return "print/report";
        } catch (ReportRunException | IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:" + url(id, "", all);
        }
    }

    /** The choices of one filter, in the scope of this report; the shape the panel's remote pickers read. */
    @GetMapping("/{id}/choices/{parameter}")
    public ResponseEntity<List<Map<String, String>>> choices(@PathVariable Long id, @PathVariable String parameter, @RequestParam(defaultValue = "") String q) {
        try {
            return ResponseEntity.ok(reports.choices(reports.open(id), parameter, q).stream()
                    .map(choice -> Map.of("value", choice.id(), "label", choice.name())).toList());
        } catch (ReportRunException e) {
            return ResponseEntity.status(503).build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    // ------------------------------------------------------------------

    private void page(Opened opened, Model model) {
        model.addAttribute("activePage", "custom-reports");
        model.addAttribute("report", opened.report());
        model.addAttribute("parameters", opened.parameters());
        model.addAttribute("scope", opened.scope());
        model.addAttribute("author", SecurityUtils.hasPermission(PermissionCodes.GET_REPORT_BUILDER));
    }

    private void fill(Model model, Outcome outcome) {
        model.addAttribute("filled", outcome.filled());
        model.addAttribute("pickedLabels", outcome.pickedLabels());
        model.addAttribute("shown", outcome.shown());
        ReportResult result = outcome.result();
        if (result == null) {
            return;
        }
        model.addAttribute("result", result);
        model.addAttribute("rows", texts(result));
        model.addAttribute("excelUrl", url(outcome.opened().report().getId(), "/export", sent(outcome.filled())));
        model.addAttribute("printUrl", url(outcome.opened().report().getId(), "/print", sent(outcome.filled())));
        Map<String, Object> chart = chart(outcome);
        model.addAttribute("chart", chart);
        model.addAttribute("chartJson", chart == null ? null : JsonForScript.write(chart));
    }

    static List<List<String>> texts(ReportResult result) {
        List<List<String>> rows = new ArrayList<>(result.rows().size());
        for (Object[] row : result.rows()) {
            List<String> cells = new ArrayList<>(row.length);
            for (Object cell : row) {
                cells.add(ReportCells.text(cell));
            }
            rows.add(cells);
        }
        return rows;
    }

    /** The first points only, and the page says so: a chart of a thousand bars shows nothing. */
    private static Map<String, Object> chart(Outcome outcome) {
        var chart = outcome.opened().version().getChart();
        ReportResult result = outcome.result();
        if (chart == null || result.rows().isEmpty()) {
            return null;
        }
        int label = result.columns().indexOf(chart.labelColumn());
        int value = result.columns().indexOf(chart.valueColumn());
        if (label < 0 || value < 0) {
            return null;
        }
        List<Object[]> rows = result.rows().subList(0, Math.min(CHART_POINTS, result.rows().size()));
        Map<String, Object> drawn = new LinkedHashMap<>();
        drawn.put("kind", "line".equals(chart.kind()) ? "line" : "bar");
        drawn.put("title", chart.valueColumn());
        drawn.put("labels", rows.stream().map(row -> ReportCells.text(row[label])).toList());
        drawn.put("values", rows.stream().map(row -> row[value] instanceof java.math.BigDecimal number ? number : null).toList());
        drawn.put("cut", result.rows().size() > CHART_POINTS || result.more());
        return drawn;
    }

    private static Map<String, String> chosen(Map<String, String> all) {
        Map<String, String> chosen = new LinkedHashMap<>();
        all.forEach((name, value) -> {
            if (name.startsWith(FILTER)) {
                chosen.put(name.substring(FILTER.length()), value);
            }
        });
        return chosen;
    }

    private static Map<String, String> sent(Map<String, String> filled) {
        Map<String, String> sent = new LinkedHashMap<>();
        filled.forEach((name, value) -> sent.put(FILTER + name, value));
        return sent;
    }

    private static String url(Long id, String page, Map<String, String> filters) {
        UriComponentsBuilder url = UriComponentsBuilder.fromPath("/custom-reports/" + id + page).queryParam("run", "1");
        filters.forEach((name, value) -> {
            if (name.startsWith(FILTER) && value != null && !value.isBlank()) {
                url.queryParam(name, "{" + name + "}");
            }
        });
        return url.encode().buildAndExpand(filters).toUriString();
    }
}
