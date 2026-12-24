package com.hnp.backendofflinefirst.web.excuse;

import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.GroupBy;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseQueries.GroupRow;
import com.hnp.backendofflinefirst.excuse.service.ExcuseReader;
import com.hnp.backendofflinefirst.service.ManagementReportService;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.util.ExcelUtils.ReportSheet;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.util.List;

/** «گزارش عذرها» (V79): who said a round could not be done, why, and what the supervisors made of it. */
@Controller
@RequestMapping("/reports/excuses")
@RequiredArgsConstructor
public class ExcuseReportWebController {

    private static final int LONGEST_WINDOW_DAYS = 365;

    private final ExcuseReader reader;
    private final ListExportSupport exportSupport;

    public record Table(String title, List<GroupRow> rows) {
    }

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/reports')")
    public String report(@RequestParam(defaultValue = "30") int days, Model model) {
        model.addAttribute("activePage", "reports-excuses");
        model.addAttribute("days", window(days));
        model.addAttribute("tables", tables(from(days)));
        model.addAttribute("skippedRuns", reader.skippedRuns(from(days)));
        return "reports/excuses";
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/reports')")
    public void export(@RequestParam(defaultValue = "30") int days, HttpServletResponse response) throws IOException {
        exportSupport.writeSheets(response, "report-excuses.xlsx", tables(from(days)).stream()
                .map(table -> new ReportSheet("به تفکیک " + table.title(),
                        new String[]{table.title(), "کل", "انجام‌نشده", "ناتمام", "پذیرفته", "ردشده", "در انتظار"},
                        ListExportSupport.rows(table.rows(), r -> new Object[]{
                                r.label(), r.total(), r.notDone(), r.unfinished(), r.approved(), r.rejected(), r.waiting()})))
                .toList());
    }

    private List<Table> tables(long from) {
        return List.of(new Table("دلیل", reader.grouped(GroupBy.REASON, from)),
                new Table("واحد", reader.grouped(GroupBy.UNIT, from)),
                new Table("درخواست‌دهنده", reader.grouped(GroupBy.REQUESTER, from)),
                new Table("تصمیم‌گیرنده", reader.grouped(GroupBy.DECIDER, from)));
    }

    private static long from(int days) {
        return ManagementReportService.defaultWindowStart(window(days));
    }

    private static int window(int days) {
        return Math.max(1, Math.min(days, LONGEST_WINDOW_DAYS));
    }
}
