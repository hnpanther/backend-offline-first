package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.ActionReasonRow;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.ComplianceRow;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.EntrySourceRow;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.NfcHealthRow;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.OperatorRow;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.OutOfRangeRow;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.OverviewSummary;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.SilentAssetRow;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.TrendPoint;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.UnitWorkloadRow;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import com.hnp.backendofflinefirst.util.ExcelUtils.ReportSheet;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The management reports (reports.md §2–§7) as Excel files. Each file is built from the
 * <b>same service calls, window and filters</b> as its page, so a number in the file is the number
 * on the screen: nothing here computes a figure of its own.
 *
 * <p>Several tables on one page become several sheets in one workbook. Counts and rates are numeric
 * cells (a rate is a percentage rounded to one decimal, as the page prints it); durations are the
 * page's own Persian wording. Lists that the page pages — breached readings, NFC faults, silent
 * assets — are written in full up to the export ceiling, in the page's order.
 */
@Service
@RequiredArgsConstructor
public class ManagementReportExportService {

    /** NFC faults are read in the page's own size, so the export never binds an unbounded id list. */
    private static final int NFC_PAGE = 250;

    private final ManagementReportService reports;
    private final AppSettingsService appSettingsService;
    private final DateUtils dateUtils;

    public void overview(long from, int days, HttpServletResponse response) throws IOException {
        OverviewSummary s = reports.overview(from, null);
        List<Object[]> summary = List.of(
                row("بازه (روز)", days),
                row("تولیدشده", s.generated()),
                row("ارسال‌شده", s.submitted()),
                row("به‌موقع", s.onTime()),
                row("منقضی", s.expired()),
                row("نرخ تحقق به‌موقع (٪)", percent(s.complianceRate())),
                row("نرخ تحقق با احتساب عذر (٪)", percent(s.adjustedRate())),
                row("عذر موجه", s.excused()),
                row("قرائت در محدوده خطر", s.dangerReadings()),
                row("قرائت در محدوده هشدار", s.warningReadings()),
                row("باز و گذشته از مهلت", s.overdueNow()),
                row("کل باز", s.openNow()),
                row("خرابی NFC باز", s.openNfcFaults()),
                row("ابطال‌شده", s.voided()),
                row("ثبت دستی (بدون اسکن)", s.manualEntries()),
                row("کل قرائت", s.totalEntries()),
                row("سهم ثبت دستی (٪)", percent(s.manualRate())));
        List<Object[]> trend = new ArrayList<>();
        for (TrendPoint p : reports.monthlyTrend(DateUtils.TEHRAN)) {
            trend.add(row(p.label(), p.generated(), p.submitted(), p.onTime(), percent(p.complianceRate())));
        }
        write(response, "report-overview.xlsx", List.of(
                new ReportSheet("خلاصه", new String[]{"شاخص", "مقدار"}, summary),
                new ReportSheet("روند ماهانه", new String[]{"ماه", "تولیدشده", "ارسال‌شده", "به‌موقع", "نرخ تحقق (٪)"}, trend)));
    }

    public void compliance(long from, HttpServletResponse response) throws IOException {
        String[] full = {"واحد", "کل", "ارسال‌شده", "به‌موقع", "با تأخیر", "منقضی", "لغو", "ابطال", "باز",
                "میانه تأخیر", "صدک ۹۰", "نرخ تحقق (٪)", "عذر موجه", "با احتساب عذر (٪)"};
        List<Object[]> byUnit = new ArrayList<>();
        for (ComplianceRow r : reports.complianceByUnit(from, null)) {
            byUnit.add(row(r.groupLabel(), r.total(), r.submitted(), r.onTime(), r.late(), r.expired(),
                    r.cancelled(), r.voided(), r.open(), duration(r.medianLatenessMs()),
                    duration(r.p90LatenessMs()), complianceRate(r), r.excused(), adjustedRate(r)));
        }
        write(response, "report-compliance.xlsx", List.of(
                new ReportSheet("به تفکیک واحد", full, byUnit),
                new ReportSheet("به تفکیک قالب", shortHeaders("قالب"), shortRows(reports.complianceByTemplate(from, null))),
                new ReportSheet("به تفکیک دسته", shortHeaders("دسته"), shortRows(reports.complianceByCategory(from, null)))));
    }

    public void exceptions(long from, boolean dangerOnly, Long unitId, HttpServletResponse response) throws IOException {
        List<Object[]> rows = new ArrayList<>();
        for (OutOfRangeRow r : reports.outOfRangeForExport(from, null, dangerOnly, unitId, exportLimit())) {
            rows.add(row(r.severity() == FieldValidationSeverity.DANGER ? "خطر" : "هشدار",
                    r.assetCode(), r.assetName(), r.subFunctionTag(),
                    r.fieldLabel() != null ? r.fieldLabel() : r.fieldKey(),
                    r.value(), r.unit(), r.rangeSummary(), dateUtils.format(r.readingAt()),
                    r.operatorName(), r.logSheetId()));
        }
        write(response, "report-exceptions.xlsx", List.of(new ReportSheet("قرائت‌های خارج از محدوده",
                new String[]{"شدت", "کد دارایی", "نام دارایی", "تگ", "پارامتر", "مقدار", "واحد اندازه‌گیری",
                        "بازه مجاز", "زمان قرائت", "اپراتور", "لاگ‌شیت"}, rows)));
    }

    public void dataQuality(long from, HttpServletResponse response) throws IOException {
        List<Object[]> sources = new ArrayList<>();
        for (EntrySourceRow r : reports.entrySourceSplit(from, null)) {
            sources.add(row(r.unitLabel(), r.total(), r.scanned(), r.manual(), percent(r.manualRate())));
        }
        List<Object[]> faults = new ArrayList<>();
        int max = exportLimit();
        for (int page = 0; faults.size() < max; page++) {
            ManagementReportService.NfcFaultPage chunk = reports.openNfcFaultsPage(page, NFC_PAGE);
            for (NfcHealthRow r : chunk.rows()) {
                faults.add(row(r.assetCode(), r.assetName(), r.openReports(),
                        dateUtils.format(r.oldestReportedAt()), r.lastReason()));
            }
            if (chunk.rows().size() < NFC_PAGE) {
                break;
            }
        }
        List<Object[]> silent = new ArrayList<>();
        for (SilentAssetRow r : reports.assetsWithoutRecentReadingsForExport(from, max)) {
            silent.add(row(r.assetCode(), r.assetName(), r.subFunctionTag(),
                    r.lastReadingAt() == null ? "هرگز" : dateUtils.format(r.lastReadingAt())));
        }
        write(response, "report-data-quality.xlsx", List.of(
                new ReportSheet("نحوه ثبت", new String[]{"واحد", "کل قرائت", "با اسکن", "دستی", "سهم ثبت دستی (٪)"}, sources),
                new ReportSheet("خرابی NFC باز", new String[]{"کد دارایی", "نام دارایی", "گزارش باز", "قدیمی‌ترین گزارش", "آخرین توضیح"}, faults),
                new ReportSheet("بدون قرائت اخیر", new String[]{"کد دارایی", "نام دارایی", "تگ ساب‌فانکشن", "آخرین قرائت"}, silent)));
    }

    public void workforce(long from, HttpServletResponse response) throws IOException {
        List<Object[]> operators = new ArrayList<>();
        for (OperatorRow r : reports.operatorProductivity(from, null)) {
            operators.add(row(r.fullName() != null ? r.fullName() : r.username(), r.username(), r.personnelCode(),
                    r.shift(), r.submitted(), r.late(), duration(r.avgHandlingMs()), percent(r.lateRate())));
        }
        List<Object[]> units = new ArrayList<>();
        for (UnitWorkloadRow r : reports.unitWorkload(from, null)) {
            units.add(row(r.unitLabel(), r.totalSheets(), r.activeOperators(), round1(r.sheetsPerOperator()),
                    r.claimed(), r.assigned(), percent(r.selfServeRate())));
        }
        write(response, "report-workforce.xlsx", List.of(
                new ReportSheet("اپراتورها", new String[]{"اپراتور", "نام کاربری", "کد پرسنلی", "شیفت", "تکمیل‌شده",
                        "با تأخیر", "میانگین زمان رسیدگی", "نرخ تأخیر (٪)"}, operators),
                new ReportSheet("واحدها", new String[]{"واحد", "کل لاگ‌شیت", "اپراتور فعال", "به ازای هر اپراتور",
                        "پیک‌آپ", "انتساب", "خودگردانی (٪)"}, units)));
    }

    /** The page's own limit of 300 rows: a file of the same list, not a longer one. */
    public void actions(long from, int limit, HttpServletResponse response) throws IOException {
        List<Object[]> rows = new ArrayList<>();
        for (ActionReasonRow r : reports.actionReasons(from, null, limit)) {
            rows.add(row(r.action(), r.logSheetId(), r.templateName(), r.actorName(),
                    dateUtils.format(r.actionAt()), r.comment()));
        }
        write(response, "report-actions.xlsx", List.of(new ReportSheet("اقدامات",
                new String[]{"اقدام", "لاگ‌شیت", "قالب", "انجام‌دهنده", "زمان", "توضیح"}, rows)));
    }

    // ------------------------------------------------------------------ helpers

    private static String[] shortHeaders(String group) {
        return new String[]{group, "کل", "ارسال‌شده", "به‌موقع", "با تأخیر", "منقضی", "باز", "نرخ تحقق (٪)", "لغو",
                "عذر موجه", "با احتساب عذر (٪)"};
    }

    private static List<Object[]> shortRows(List<ComplianceRow> source) {
        List<Object[]> rows = new ArrayList<>(source.size());
        for (ComplianceRow r : source) {
            rows.add(row(r.groupLabel(), r.total(), r.submitted(), r.onTime(), r.late(), r.expired(), r.open(),
                    complianceRate(r), r.cancelled(), r.excused(), adjustedRate(r)));
        }
        return rows;
    }

    /** The rate, or an empty cell where the page prints «—». */
    private static Object complianceRate(ComplianceRow r) {
        return r.hasComplianceRate() ? percent(r.complianceRate()) : null;
    }

    private static Object adjustedRate(ComplianceRow r) {
        return r.hasAdjustedRate() ? percent(r.adjustedRate()) : null;
    }

    private static Object[] row(Object... values) {
        return values;
    }

    /** As the page prints it: one decimal. */
    static double percent(double rate) {
        return round1(rate);
    }

    private static double round1(double value) {
        return Math.round(value * 10d) / 10d;
    }

    private String duration(Long millis) {
        return millis == null ? "—" : dateUtils.formatDuration(millis);
    }

    private int exportLimit() {
        return Math.max(1, appSettingsService.getExcelExportMaxRows()) + 1; // +1 tells the writer it was cut
    }

    private void write(HttpServletResponse response, String filename, List<ReportSheet> sheets) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        ExcelUtils.writeReport(response, filename, sheets, max, FaMessages.exportTruncated(max));
    }
}
