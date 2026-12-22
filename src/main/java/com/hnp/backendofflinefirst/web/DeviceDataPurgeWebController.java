package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.DeviceDataPurgeKind;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.DeviceDataPurgeService;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;

/**
 * «دیتای پاک‌شده از تبلت‌ها» (V77): undelivered work the tablets removed under the data-age ceiling.
 * Read-only. Like «نشست‌های اپ موبایل», it is about tablets and is not narrowed to a unit.
 */
@Controller
@RequestMapping("/device-data-purges")
@RequiredArgsConstructor
public class DeviceDataPurgeWebController {

    private final DeviceDataPurgeService purgeService;
    private final AppSettingsService appSettingsService;
    private final ListExportSupport exportSupport;

    /** An unknown {@code kind} shows every kind, and the select then says so. */
    @GetMapping
    @PreAuthorize("hasAuthority('GET:/device-data-purges')")
    public String list(@RequestParam(required = false) String q,
                       @RequestParam(required = false) String kind,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        DeviceDataPurgeKind kindFilter = DeviceDataPurgeService.kindOf(kind);
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var result = purgeService.list(q, kindFilter, WebListSupport.pageable(page, pageSize));

        model.addAttribute("activePage", "device-data-purges");
        model.addAttribute("purges", result.getContent());
        model.addAttribute("kinds", DeviceDataPurgeKind.values());
        model.addAttribute("kindFilter", kindFilter);
        model.addAttribute("activeFilterCount", kindFilter == null ? 0 : 1);
        model.addAttribute("deviceRetention", appSettingsService.getDeviceRetention());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        return "device-data-purges";
    }

    /** «خروجی اکسل»: the page's own query and order, up to the export ceiling. */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/device-data-purges')")
    public void export(@RequestParam(required = false) String q,
                       @RequestParam(required = false) String kind,
                       HttpServletResponse response) throws IOException {
        var purges = purgeService.list(q, DeviceDataPurgeService.kindOf(kind), exportSupport.newestFirst());
        exportSupport.write(response, "device-data-purges-export.xlsx", "device-data-purges", new String[]{
                "شناسه", "نوع", "عنوان", "شناسهٔ لاگ‌شیت", "شناسهٔ ثبت فرم", "تعداد فایل", "صاحب کار",
                "آخرین تغییر", "زمان پاک‌شدن", "دستگاه", "شمارهٔ دستگاه", "گزارش‌دهنده", "زمان گزارش", "نسخهٔ برنامه"
        }, ListExportSupport.rows(purges, p -> new Object[]{
                p.getId(), p.getKind().getLabelFa(), p.getTitle(), p.getLogSheetId(), p.getFormSubmissionId(),
                p.getFileCount(), p.getOwnerUsername(), exportSupport.date(p.getLastActivityAt()),
                exportSupport.date(p.getPurgedAt()), p.getDeviceLabel(), p.getDeviceId(),
                p.getReportedByUsername(), exportSupport.date(p.getReceivedAt()), p.getAppVersion()
        }));
    }
}
