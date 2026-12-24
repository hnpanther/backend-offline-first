package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.SilentTabletView;
import com.hnp.backendofflinefirst.domain.TabletIdentity;
import com.hnp.backendofflinefirst.repository.SilentTabletQuery;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.SilentTabletService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import com.hnp.backendofflinefirst.util.DateUtils;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «تبلت‌های بی‌خبر» (V80): tablets that have not contacted the server for the configured time while
 * work is waiting on them. ADMIN's alone, plant-wide.
 */
@Controller
@RequestMapping("/silent-tablets")
@RequiredArgsConstructor
public class SilentTabletWebController {

    private static final String[] INVENTORY_LABELS = {"راند", "نسخهٔ راند", "فرم", "گزارش NFC", "فایل", "پیش‌نویس باز"};

    private final SilentTabletService silentTablets;
    private final AppSettingsService appSettings;
    private final ListExportSupport exportSupport;
    private final DateUtils dateUtils;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/silent-tablets')")
    public String list(@RequestParam(required = false) String q,
                       @RequestParam(required = false) String view,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        long now = System.currentTimeMillis();
        SilentTabletView shown = SilentTabletView.of(view);
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        var result = silentTablets.list(shown, q, now, WebListSupport.unsortedPageable(page, pageSize));

        Map<SilentTabletQuery.Row, String> silentFor = new LinkedHashMap<>();
        Map<SilentTabletQuery.Row, String> inventories = new LinkedHashMap<>();
        for (SilentTabletQuery.Row row : result.getContent()) {
            silentFor.put(row, silentFor(row, now));
            inventories.put(row, inventory(row.inventory()));
        }
        model.addAttribute("activePage", "silent-tablets");
        model.addAttribute("tablets", result.getContent());
        model.addAttribute("silentFor", silentFor);
        model.addAttribute("inventories", inventories);
        model.addAttribute("views", SilentTabletView.values());
        model.addAttribute("viewFilter", shown);
        model.addAttribute("activeFilterCount", shown == SilentTabletView.SILENT ? 0 : 1);
        model.addAttribute("silentHours", appSettings.getSilentTabletHours());
        model.addAttribute("enrollmentEnabled", appSettings.isDeviceEnrollmentEnabled());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        return "silent-tablets";
    }

    /** «خروجی اکسل»: the page's own query and order, up to the export ceiling. */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/silent-tablets')")
    public void export(@RequestParam(required = false) String q,
                       @RequestParam(required = false) String view,
                       HttpServletResponse response) throws IOException {
        long now = System.currentTimeMillis();
        List<SilentTabletQuery.Row> rows = silentTablets.list(
                SilentTabletView.of(view), q, now, exportSupport.unsorted()).getContent();
        exportSupport.write(response, "silent-tablets-export.xlsx", "silent-tablets", new String[]{
                "شناسه", "شناخته‌شده با", "نام دستگاه", "کد اموال", "آخرین کاربر", "نام کاربری", "آخرین تماس",
                "بی‌خبر به مدت", "راند باز", "ارسال‌نشده", "ریز ارسال‌نشده", "قدیمی‌ترین ارسال‌نشده",
                "زمان گزارش ارسال‌نشده", "نسخهٔ برنامه", "وضعیت", "توضیح", "ثبت‌کنندهٔ غیرعملیاتی", "زمان غیرعملیاتی شدن"
        }, ListExportSupport.rows(rows, t -> new Object[]{
                t.id(), t.identity() == TabletIdentity.DEVICE ? "دستگاه ثبت‌شده" : "نشست کاربر", t.label(), t.tag(),
                t.userName(), t.username(), exportSupport.date(t.lastContactAt()), silentFor(t, now), t.openRounds(),
                t.undelivered(), inventory(t.inventory()), exportSupport.date(t.undeliveredOldestAt()),
                exportSupport.date(t.reportedAt()), t.appVersion(), statusLabel(t), t.note(), t.excludedBy(),
                exportSupport.date(t.excludedAt())
        }));
    }

    /** Marks a tablet as not operational, or as operational again. */
    @PostMapping("/operational")
    @PreAuthorize("hasAuthority('POST:/silent-tablets/operational')")
    public String setOperational(@RequestParam TabletIdentity identity, @RequestParam long id,
                                 @RequestParam boolean operational, @RequestParam(required = false) String note,
                                 RedirectAttributes ra) {
        try {
            silentTablets.setOperational(identity, id, operational, note,
                    SecurityUtils.currentUserId(), System.currentTimeMillis());
            ra.addFlashAttribute("successMessage", operational
                    ? "تبلت دوباره عملیاتی شد و در صورت بی‌خبری هشدار می‌دهد."
                    : "تبلت غیرعملیاتی شد و دیگر برای آن هشدار داده نمی‌شود.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/silent-tablets";
    }

    /** As the page's badge reads. */
    static String statusLabel(SilentTabletQuery.Row row) {
        if (row.excludedAt() != null) {
            return "غیرعملیاتی";
        }
        if (row.setAsideByRegister()) {
            return "غیرعملیاتی (" + TabletWebController.lifecycleLabel(row.lifecycle().name()) + ")";
        }
        return row.silent() ? "بی‌خبر" : "عملیاتی";
    }

    private String silentFor(SilentTabletQuery.Row row, long now) {
        return row.lastContactAt() == null ? "" : dateUtils.formatDuration(Math.max(0, now - row.lastContactAt()));
    }

    /** «۲ راند، ۱ فرم»: the parts of the tablet's own count that are not zero. */
    static String inventory(String counts) {
        if (counts == null) {
            return "";
        }
        String[] parts = counts.split(" / ");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length && i < INVENTORY_LABELS.length; i++) {
            if (!"0".equals(parts[i])) {
                out.append(out.isEmpty() ? "" : "، ").append(parts[i]).append(' ').append(INVENTORY_LABELS[i]);
            }
        }
        return out.toString();
    }
}
