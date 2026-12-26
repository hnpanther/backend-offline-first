package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.deviceclock.domain.ClockIssue;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReport;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReportFilter;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockSubject;
import com.hnp.backendofflinefirst.deviceclock.service.DeviceClockReports;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.LogSheetViewHelper;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «اختلاف ساعت تبلت‌ها» (V81): rounds and forms recorded while a tablet's clock was wrong. ADMIN's
 * alone, plant-wide and read-only.
 */
@Controller
@RequestMapping("/clock-reports")
@RequiredArgsConstructor
public class ClockReportWebController {

    private final DeviceClockReports clockReports;
    private final ReferenceLabelService labels;
    private final ListExportSupport exportSupport;
    private final DateUtils dateUtils;

    /** An unknown {@code issue} or {@code subject} shows every one, and the select then says so. */
    @GetMapping
    @PreAuthorize("hasAuthority('GET:/clock-reports')")
    public String list(@RequestParam Map<String, String> params,
                       @RequestParam(required = false) Long unitId,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        ClockReportFilter filter = filter(params, unitId);
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var result = clockReports.list(filter, WebListSupport.unsortedPageable(page, pageSize));

        Map<ClockReport, String> differences = new LinkedHashMap<>();
        result.forEach(row -> differences.put(row, difference(row)));
        model.addAttribute("activePage", "clock-reports");
        model.addAttribute("reports", result.getContent());
        model.addAttribute("differences", differences);
        model.addAttribute("filter", filter);
        model.addAttribute("issues", ClockIssue.values());
        model.addAttribute("subjects", ClockSubject.values());
        model.addAttribute("units", labels.operationalUnitLabels());
        model.addAttribute("fromInput", dateUtils.formatInputHidden(filter.fromAt()));
        model.addAttribute("toInput", dateUtils.formatInputHidden(filter.toAt()));
        model.addAttribute("activeFilterCount", filter.activeCount());
        WebListSupport.addPagination(model, result, params.get("q"), page, pageSize);
        return "clock-reports";
    }

    /** «خروجی اکسل»: the page's own query and order, up to the export ceiling. */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/clock-reports')")
    public void export(@RequestParam Map<String, String> params, @RequestParam(required = false) Long unitId,
                       HttpServletResponse response) throws IOException {
        List<ClockReport> rows = clockReports.list(filter(params, unitId), exportSupport.unsorted()).getContent();
        exportSupport.write(response, "clock-reports-export.xlsx", "clock-reports", new String[]{
                "شناسه", "وضعیت زمان", "اختلاف", "نوع کار", "شناسهٔ کار", "عنوان", "نگه‌داشته‌شده برای بررسی", "واحد",
                "کاربر", "دستگاه", "شمارهٔ دستگاه", "زمان ثبت‌شده", "زمانی که تبلت گفت", "زمان دریافت"
        }, ListExportSupport.rows(rows, r -> new Object[]{
                r.id(), r.issue().getLabelFa(), difference(r), r.subject().getLabelFa(), r.subjectId(), r.title(),
                r.keptForReview() ? "بله" : "", r.unitName(), r.userName(), r.deviceLabel(), r.deviceId(),
                exportSupport.date(r.storedAt()), exportSupport.date(r.reportedAt()), exportSupport.date(r.receivedAt())
        }));
    }

    private ClockReportFilter filter(Map<String, String> params, Long unitId) {
        return new ClockReportFilter(params.get("q"), ClockIssue.of(params.get("issue")),
                ClockSubject.of(params.get("subject")), unitId,
                dateUtils.parseInput(params.get("fromAt")), dateUtils.parseInput(params.get("toAt")));
    }

    /** How far off the tablet's clock was, and which way. */
    static String difference(ClockReport row) {
        return switch (row.issue()) {
            case BEHIND_SERVER -> "دست‌کم " + LogSheetViewHelper.durationFa(row.behindMs()) + " عقب";
            case FUTURE_REPLACED -> row.reportedAt() == null ? ""
                    : LogSheetViewHelper.durationFa(row.reportedAt() - row.storedAt()) + " جلو";
            case CORRECTED -> LogSheetViewHelper.durationFa(Math.abs(row.offsetMs())) + (row.offsetMs() > 0 ? " عقب" : " جلو");
        };
    }
}
