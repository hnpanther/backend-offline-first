package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.ui.ListExportSupport;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.hnp.backendofflinefirst.dto.SelectOptionDto;
import com.hnp.backendofflinefirst.dto.TabletInventoryForm;
import com.hnp.backendofflinefirst.entity.Device;
import com.hnp.backendofflinefirst.entity.MobileInventoryEnrolment;
import com.hnp.backendofflinefirst.entity.MobileInventoryItem;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.DeviceRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.TabletInventoryService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.WebListSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The physical tablet register. Enrolment itself stays on {@code /devices}. */
@Controller
@RequestMapping("/tablets")
@RequiredArgsConstructor
public class TabletWebController {

    private final TabletInventoryService tablets;
    private final AppSettingsService appSettings;
    private final OperationalUnitRepository units;
    private final UserRepository users;
    private final DeviceRepository devices;
    private final ListExportSupport exportSupport;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/tablets')")
    public String list(@RequestParam(required = false) String q,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        int pageSize = size != null ? size : WebListSupport.DEFAULT_SIZE;
        Page<MobileInventoryItem> result = tablets.page(q, WebListSupport.pageable(page, pageSize));
        List<MobileInventoryItem> rows = result.getContent();
        Map<Long, MobileInventoryEnrolment> links = tablets.activeLinks(
                rows.stream().map(MobileInventoryItem::getId).toList());
        model.addAttribute("activePage", "tablets");
        model.addAttribute("tablets", rows);
        model.addAttribute("links", links);
        model.addAttribute("unitNames", unitNames(rows));
        model.addAttribute("personNames", personNames(rows, List.of()));
        model.addAttribute("deviceNames", deviceNames(links.values().stream().map(MobileInventoryEnrolment::getDeviceId).toList()));
        model.addAttribute("enrollmentEnabled", appSettings.isDeviceEnrollmentEnabled());
        WebListSupport.addPagination(model, result, q, page, pageSize);
        return "tablets";
    }

    /**
     * «خروجی اکسل» (roadmap §67): the register as the page reads it — the reader's units and the
     * search, newest first — up to the export ceiling. Reuses {@code GET:/tablets}.
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('GET:/tablets')")
    public void export(@RequestParam(required = false) String q, HttpServletResponse response) throws IOException {
        List<MobileInventoryItem> rows = tablets.page(q, exportSupport.newestFirst()).getContent();
        Map<Long, MobileInventoryEnrolment> links = new HashMap<>();
        List<Long> ids = rows.stream().map(MobileInventoryItem::getId).toList();
        for (int from = 0; from < ids.size(); from += 1_000) {
            links.putAll(tablets.activeLinks(ids.subList(from, Math.min(ids.size(), from + 1_000))));
        }
        Map<Long, String> unitNames = unitNames(rows);
        Map<Long, String> personNames = personNames(rows, List.of());
        Map<Long, String> deviceNames = deviceNames(links.values().stream().map(MobileInventoryEnrolment::getDeviceId).toList());
        exportSupport.write(response, "tablets-export.xlsx", "tablets", new String[]{
                "شناسه", "کد اموال", "نام نمایشی", "نوع", "سازنده", "مدل", "سریال", "سیم‌کارت", "IMEI 1", "IMEI 2",
                "نصب", "نسخه", "واحد", "تحویل‌گیرنده", "شمارهٔ دستگاه ثبت‌شده", "دستگاه ثبت‌شده", "وضعیت", "یادداشت"
        }, ListExportSupport.rows(rows, t -> {
            MobileInventoryEnrolment link = links.get(t.getId());
            return new Object[]{
                    t.getId(), t.getTag(), t.getDisplayName(),
                    t.getDeviceClass() == null ? "" : ("PHONE".equals(t.getDeviceClass().name()) ? "گوشی" : "تبلت"),
                    t.getManufacturer(), t.getModel(), t.getSerialNumber(), t.isHasSim() ? t.getSimSerial() : "",
                    t.getImei1(), t.getImei2(),
                    t.getInstallationChannel() == null ? "نامشخص" : t.getInstallationChannel().name(),
                    t.getInstalledVersion(),
                    t.getOperationalUnitId() == null ? "" : unitNames.get(t.getOperationalUnitId()),
                    t.getCustodianUserId() == null ? "" : personNames.get(t.getCustodianUserId()),
                    link == null ? null : link.getDeviceId(),
                    link == null ? "" : deviceNames.get(link.getDeviceId()),
                    lifecycleLabel(t.getLifecycle() == null ? null : t.getLifecycle().name()),
                    t.getNotes()
            };
        }));
    }

    /** As the page's badge reads. */
    static String lifecycleLabel(String lifecycle) {
        if (lifecycle == null) {
            return "";
        }
        return switch (lifecycle) {
            case "SPARE" -> "یدکی";
            case "IN_SERVICE" -> "در خدمت";
            case "REPAIR" -> "تعمیر";
            case "RETIRED" -> "بازنشسته";
            default -> lifecycle;
        };
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('GET:/tablets')")
    public String detail(@PathVariable long id, Model model, RedirectAttributes ra) {
        MobileInventoryItem item;
        try {
            item = tablets.getVisible(id);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/tablets";
        }
        MobileInventoryEnrolment link = tablets.activeLink(id);
        var timeline = tablets.timeline(id);
        model.addAttribute("activePage", "tablets");
        model.addAttribute("item", item);
        model.addAttribute("link", link);
        model.addAttribute("events", timeline);
        model.addAttribute("unitNames", unitNames(List.of(item)));
        List<Long> people = new java.util.ArrayList<>();
        for (var event : timeline) {
            people.add(event.getActorUserId());
            if (event.getCustodianBeforeId() != null) {
                people.add(event.getCustodianBeforeId());
            }
            if (event.getCustodianAfterId() != null) {
                people.add(event.getCustodianAfterId());
            }
        }
        model.addAttribute("personNames", personNames(List.of(item), people));
        model.addAttribute("enrollmentEnabled", appSettings.isDeviceEnrollmentEnabled());
        model.addAttribute("unitOption", optionForUnit(item.getOperationalUnitId()));
        model.addAttribute("userOption", optionForUser(item.getCustodianUserId()));
        model.addAttribute("deviceOption", link == null ? null : optionForDevice(link.getDeviceId()));
        return "tablet-detail";
    }

    @GetMapping("/options/units")
    @PreAuthorize("hasAuthority('GET:/tablets')")
    @ResponseBody
    public List<SelectOptionDto> unitOptions(@RequestParam(required = false) String q) {
        return tablets.unitOptions(q);
    }

    @GetMapping("/options/users")
    @PreAuthorize("hasAuthority('GET:/tablets')")
    @ResponseBody
    public List<SelectOptionDto> userOptions(@RequestParam(required = false) String q) {
        return tablets.userOptions(q);
    }

    @GetMapping("/{id}/options/devices")
    @PreAuthorize("hasAuthority('POST:/tablets/{id}/link')")
    @ResponseBody
    public List<SelectOptionDto> deviceOptions(@PathVariable long id,
                                               @RequestParam(required = false) String q,
                                               @RequestParam(required = false) Long currentId) {
        return tablets.deviceOptions(q, id, currentId);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/tablets')")
    public String create(TabletInventoryForm form, RedirectAttributes ra) {
        try {
            MobileInventoryItem item = tablets.create(form, SecurityUtils.currentUserId(), System.currentTimeMillis());
            ra.addFlashAttribute("successMessage", "تبلت ثبت شد.");
            return "redirect:/tablets/" + item.getId();
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
            return "redirect:/tablets";
        }
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasAuthority('POST:/tablets/{id}')")
    public String update(@PathVariable long id, TabletInventoryForm form, RedirectAttributes ra) {
        try {
            tablets.update(id, form, SecurityUtils.currentUserId(), System.currentTimeMillis());
            ra.addFlashAttribute("successMessage", "مشخصات تبلت ذخیره شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/tablets/" + id;
    }

    @PostMapping("/{id}/link")
    @PreAuthorize("hasAuthority('POST:/tablets/{id}/link')")
    public String link(@PathVariable long id,
                       @RequestParam(required = false) Long deviceId,
                       @RequestParam(required = false) Long expectedVersion,
                       RedirectAttributes ra) {
        try {
            tablets.link(id, deviceId, expectedVersion, SecurityUtils.currentUserId(), System.currentTimeMillis());
            ra.addFlashAttribute("successMessage", "اتصال تبلت ذخیره شد.");
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/tablets/" + id;
    }

    private Map<Long, String> unitNames(List<MobileInventoryItem> rows) {
        Set<Long> ids = new HashSet<>();
        for (MobileInventoryItem item : rows) {
            if (item.getOperationalUnitId() != null) {
                ids.add(item.getOperationalUnitId());
            }
        }
        Map<Long, String> names = new HashMap<>();
        if (!ids.isEmpty()) {
            for (OperationalUnit unit : units.findAllById(ids)) {
                names.put(unit.getId(), TabletInventoryService.unitLabel(unit));
            }
        }
        return names;
    }

    private Map<Long, String> personNames(List<MobileInventoryItem> rows, List<Long> extraIds) {
        Set<Long> ids = new HashSet<>(extraIds);
        for (MobileInventoryItem item : rows) {
            if (item.getCustodianUserId() != null) {
                ids.add(item.getCustodianUserId());
            }
        }
        Map<Long, String> names = new HashMap<>();
        if (!ids.isEmpty()) {
            for (User user : users.findAllById(ids)) {
                names.put(user.getId(), TabletInventoryService.personLabel(user));
            }
        }
        return names;
    }

    private Map<Long, String> deviceNames(List<Long> deviceIds) {
        Map<Long, String> names = new HashMap<>();
        if (deviceIds.isEmpty()) {
            return names;
        }
        for (Device device : devices.findAllById(deviceIds)) {
            String label = device.getLabel() == null || device.getLabel().isBlank() ? "بدون نام" : device.getLabel();
            names.put(device.getId(), label);
        }
        return names;
    }

    private SelectOptionDto optionForUnit(Long id) {
        if (id == null) {
            return null;
        }
        return units.findById(id)
                .map(unit -> SelectOptionDto.of(String.valueOf(unit.getId()), TabletInventoryService.unitLabel(unit)))
                .orElse(null);
    }

    private SelectOptionDto optionForUser(Long id) {
        if (id == null) {
            return null;
        }
        return users.findById(id)
                .map(user -> SelectOptionDto.of(String.valueOf(user.getId()), TabletInventoryService.personLabel(user)))
                .orElse(null);
    }

    private SelectOptionDto optionForDevice(long id) {
        return devices.findById(id)
                .map(device -> SelectOptionDto.of(String.valueOf(device.getId()),
                        device.getId() + " · " + (device.getLabel() == null || device.getLabel().isBlank()
                                ? "بدون نام" : device.getLabel())))
                .orElse(null);
    }
}
