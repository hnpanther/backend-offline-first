package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.dto.AuditRetentionProgress;
import com.hnp.backendofflinefirst.dto.AttachmentSweepProgress;
import com.hnp.backendofflinefirst.dto.AuditRetentionStatusResponse;
import com.hnp.backendofflinefirst.domain.CaptureQualityLevel;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.AttachmentSweepService;
import com.hnp.backendofflinefirst.service.AuditRetentionService;
import com.hnp.backendofflinefirst.ui.AuditRetentionViewHelper;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/settings")
@RequiredArgsConstructor
public class SettingsWebController {

    @Value("${spring.application.name}")
    private String applicationName;

    @Value("${server.port}")
    private String serverPort;

    private final AppSettingsService appSettingsService;
    private final AuditRetentionService auditRetentionService;
    private final AttachmentSweepService attachmentSweepService;
    private final com.hnp.backendofflinefirst.service.MaintenanceNeedService needService;
    private final com.hnp.backendofflinefirst.service.LookupListService lookupListService;
    private final com.hnp.backendofflinefirst.service.alarm.AlarmSettings alarmSettings;

    @GetMapping
    @PreAuthorize("hasAuthority('GET:/settings')")
    public String settings(Model model) {
        model.addAttribute("activePage", "settings");
        model.addAttribute("applicationName", applicationName);
        model.addAttribute("serverPort", serverPort);
        model.addAttribute("excelExportMaxRows", appSettingsService.getExcelExportMaxRows());
        model.addAttribute("minExcelExportMaxRows", AppSettingsService.MIN_EXCEL_EXPORT_MAX_ROWS);
        model.addAttribute("maxExcelExportMaxRows", AppSettingsService.MAX_EXCEL_EXPORT_MAX_ROWS);
        model.addAttribute("auditRetentionDays", appSettingsService.getAuditRetentionDays());
        model.addAttribute("minAuditRetentionDays", AppSettingsService.MIN_AUDIT_RETENTION_DAYS);
        model.addAttribute("maxAuditRetentionDays", AppSettingsService.MAX_AUDIT_RETENTION_DAYS);
        model.addAttribute("jwtExpiryMinutes", appSettingsService.getJwtExpiryMinutes());
        model.addAttribute("minJwtExpiryMinutes", AppSettingsService.MIN_JWT_EXPIRY_MINUTES);
        model.addAttribute("maxJwtExpiryMinutes", AppSettingsService.MAX_JWT_EXPIRY_MINUTES);
        AppSettingsService.AttachmentLimits limits = appSettingsService.getAttachmentLimits();
        model.addAttribute("attachmentLimits", limits);
        model.addAttribute("captureQuality", appSettingsService.getCaptureQuality());
        model.addAttribute("captureQualityLevels", CaptureQualityLevel.values());
        model.addAttribute("minAttachmentsPerField", AppSettingsService.MIN_ATTACHMENTS_PER_FIELD);
        model.addAttribute("maxAttachmentsPerField", AppSettingsService.MAX_ATTACHMENTS_PER_FIELD);
        model.addAttribute("minMediaSeconds", AppSettingsService.MIN_MEDIA_SECONDS);
        model.addAttribute("maxMediaSeconds", AppSettingsService.MAX_MEDIA_SECONDS);
        model.addAttribute("imageAnnotationEnabled", appSettingsService.isImageAnnotationEnabled());
        model.addAttribute("nfcStrictSerialMatch", appSettingsService.isNfcStrictSerialMatch());
        model.addAttribute("nfcManualEntryEnabled", appSettingsService.isNfcManualEntryEnabled());
        model.addAttribute("tabletAssetHistoryEnabled", appSettingsService.isTabletAssetHistoryEnabled());
        model.addAttribute("tabletDocumentsEnabled", appSettingsService.isTabletDocumentsEnabled());
        model.addAttribute("deviceEnrollmentEnabled", appSettingsService.isDeviceEnrollmentEnabled());
        model.addAttribute("deviceRetention", appSettingsService.getDeviceRetention());
        model.addAttribute("minDeviceSyncedRetentionHours", AppSettingsService.MIN_DEVICE_SYNCED_RETENTION_HOURS);
        model.addAttribute("maxDeviceSyncedRetentionHours", AppSettingsService.MAX_DEVICE_SYNCED_RETENTION_HOURS);
        model.addAttribute("minDeviceUnsyncedRetentionHours", AppSettingsService.MIN_DEVICE_UNSYNCED_RETENTION_HOURS);
        model.addAttribute("maxDeviceUnsyncedRetentionHours", AppSettingsService.MAX_DEVICE_UNSYNCED_RETENTION_HOURS);
        model.addAttribute("minDeviceMaxDataAgeDays", AppSettingsService.MIN_DEVICE_MAX_DATA_AGE_DAYS);
        model.addAttribute("maxDeviceMaxDataAgeDays", AppSettingsService.MAX_DEVICE_MAX_DATA_AGE_DAYS);
        model.addAttribute("silentTabletHours", appSettingsService.getSilentTabletHours());
        model.addAttribute("minSilentTabletHours", AppSettingsService.MIN_SILENT_TABLET_HOURS);
        model.addAttribute("maxSilentTabletHours", AppSettingsService.MAX_SILENT_TABLET_HOURS);
        model.addAttribute("offlineSessionLimit", appSettingsService.getOfflineSessionLimit());
        model.addAttribute("minOfflineSessionLimitHours", AppSettingsService.MIN_DEVICE_OFFLINE_SESSION_LIMIT_HOURS);
        model.addAttribute("maxOfflineSessionLimitHours", AppSettingsService.MAX_DEVICE_OFFLINE_SESSION_LIMIT_HOURS);
        model.addAttribute("tokenExpiryLock", appSettingsService.getTokenExpiryLock());
        model.addAttribute("minTokenGraceMinutes", AppSettingsService.MIN_DEVICE_OFFLINE_SESSION_TOKEN_GRACE_MINUTES);
        model.addAttribute("maxTokenGraceMinutes", AppSettingsService.MAX_DEVICE_OFFLINE_SESSION_TOKEN_GRACE_MINUTES);
        model.addAttribute("assetCardRecentRounds", appSettingsService.getAssetCardRecentRounds());
        model.addAttribute("minAssetCardRecentRounds", AppSettingsService.MIN_ASSET_CARD_RECENT_ROUNDS);
        model.addAttribute("maxAssetCardRecentRounds", AppSettingsService.MAX_ASSET_CARD_RECENT_ROUNDS);
        model.addAttribute("assetCardHistoryMaxRounds", appSettingsService.getAssetCardHistoryMaxRounds());
        model.addAttribute("minAssetCardHistoryMaxRounds", AppSettingsService.MIN_ASSET_CARD_HISTORY_MAX_ROUNDS);
        model.addAttribute("maxAssetCardHistoryMaxRounds", AppSettingsService.MAX_ASSET_CARD_HISTORY_MAX_ROUNDS);
        // V67 — the reference list a need raised from an alarm takes its type from.
        model.addAttribute("maintenanceNeedTypeList", appSettingsService.getMaintenanceNeedTypeList());
        model.addAttribute("needTypeLists", lookupListService.findAllForPicker());
        // V70 — webhook attempts; empty means the installation's property.
        model.addAttribute("alarmWebhookMaxAttempts", appSettingsService.getAlarmWebhookMaxAttemptsOrNull());
        model.addAttribute("defaultAlarmWebhookMaxAttempts", Math.max(1, alarmSettings.getMaxAttempts()));
        model.addAttribute("minAlarmWebhookMaxAttempts", AppSettingsService.MIN_ALARM_WEBHOOK_MAX_ATTEMPTS);
        model.addAttribute("maxAlarmWebhookMaxAttempts", AppSettingsService.MAX_ALARM_WEBHOOK_MAX_ATTEMPTS);
        model.addAttribute("auditEligibleCount", auditRetentionService.countRowsEligibleForPurge());
        AuditRetentionProgress auditProgress = auditRetentionService.getProgress();
        model.addAttribute("auditRetentionProgress", auditProgress);
        model.addAttribute("auditRetentionMessageFa", AuditRetentionViewHelper.messageFa(auditProgress));

        // Estimated rather than exact-at-render: it walks the storage root, so it is a real
        // cost on a large installation. Shown so an administrator can see whether running the
        // sweep is worth anything before starting it.
        model.addAttribute("sweepEstimate", attachmentSweepService.estimate());
        model.addAttribute("sweepProgress", attachmentSweepService.getProgress());
        model.addAttribute("sweepGraceHours", attachmentSweepService.getGraceHours());
        return "settings";
    }

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/settings')")
    public String save(@RequestParam int excelExportMaxRows,
                       @RequestParam int auditRetentionDays,
                       @RequestParam int jwtExpiryMinutes,
                       @RequestParam int maxImagesPerField,
                       @RequestParam int maxAudiosPerField,
                       @RequestParam int maxVideosPerField,
                       @RequestParam int maxAudioSeconds,
                       @RequestParam int maxVideoSeconds,
                       // Checkboxes, and both of them default to ON — which makes a plain
                       // `defaultValue = "false"` actively dangerous here. An unchecked box
                       // submits nothing, but so does a form that never had the field: an
                       // older cached page, a re-submitted bookmark, a script that posts only
                       // the numeric fields. All three are indistinguishable from "the admin
                       // unticked it", and each would silently switch off a rule nobody touched.
                       // (Seen for real: a save from a stale page turned the annotation step
                       // off while this feature was being built.)
                       //
                       // The hidden marker beside each switch is what separates the two cases —
                       // Spring's own `_field` convention. Marker present: the form carried the
                       // switch, so its absence means unticked. Marker absent: the form did not
                       // ask about it, so leave the stored value alone.
                       @RequestParam(required = false) Boolean imageAnnotationEnabled,
                       @RequestParam(value = "_imageAnnotationEnabled", required = false)
                       String imageAnnotationSubmitted,
                       @RequestParam(required = false) Boolean nfcStrictSerialMatch,
                       @RequestParam(value = "_nfcStrictSerialMatch", required = false)
                       String nfcStrictSerialMatchSubmitted,
                       @RequestParam(required = false) Boolean nfcManualEntryEnabled,
                       @RequestParam(value = "_nfcManualEntryEnabled", required = false)
                       String nfcManualEntrySubmitted,
                       // V83 — what tablets show. Both default to on, so both carry the marker.
                       @RequestParam(required = false) Boolean tabletAssetHistoryEnabled,
                       @RequestParam(value = "_tabletAssetHistoryEnabled", required = false)
                       String tabletAssetHistorySubmitted,
                       @RequestParam(required = false) Boolean tabletDocumentsEnabled,
                       @RequestParam(value = "_tabletDocumentsEnabled", required = false)
                       String tabletDocumentsSubmitted,
                       // Off by default, and the marker matters more here than anywhere: a
                       // stale page posting without it must not switch enrolment on OR off.
                       @RequestParam(required = false) Boolean deviceEnrollmentEnabled,
                       @RequestParam(value = "_deviceEnrollmentEnabled", required = false)
                       String deviceEnrollmentSubmitted,
                       // Roadmap §41 — how long a round stays on the tablet. Optional, unlike the
                       // numeric fields above, for the same reason the switches carry a marker: a
                       // page cached before these fields existed posts without them, and that must
                       // leave the stored values alone rather than fail the whole save or reset
                       // them. Absent (or emptied) = not asked.
                       @RequestParam(required = false) Integer deviceSyncedRetentionHours,
                       @RequestParam(required = false) Integer deviceUnsyncedRetentionHours,
                       // The switch defaults to OFF and off is the safe side — it is what keeps an
                       // undelivered round on the tablet. The marker still matters: without it a
                       // stale page could not turn a deliberate ON back off by accident, nor the
                       // reverse.
                       @RequestParam(required = false) Boolean deviceUnsyncedPurgeEnabled,
                       @RequestParam(value = "_deviceUnsyncedPurgeEnabled", required = false)
                       String deviceUnsyncedPurgeSubmitted,
                       // V77 — the hard ceiling. Marked like the switch above, and for a stronger
                       // reason: a stale page must never turn on something that deletes field data.
                       @RequestParam(required = false) Integer deviceMaxDataAgeDays,
                       @RequestParam(required = false) Boolean deviceMaxDataAgeEnabled,
                       @RequestParam(value = "_deviceMaxDataAgeEnabled", required = false)
                       String deviceMaxDataAgeSubmitted,
                       // V80 — hours before a silent tablet is named. Optional: a stale page keeps it.
                       @RequestParam(required = false) Integer silentTabletHours,
                       // V28 — how long a signed-in tablet may work without reaching the server.
                       // Optional and marked for the same two reasons as §41's fields above: a
                       // stale page must neither fail the save nor switch the lock on or off.
                       @RequestParam(required = false) Integer offlineSessionLimitHours,
                       @RequestParam(required = false) Boolean offlineSessionLimitEnabled,
                       @RequestParam(value = "_offlineSessionLimitEnabled", required = false)
                       String offlineSessionLimitSubmitted,
                       // V55 — end the tablet session when its sign-in token expires, offline too.
                       // Optional and marked for the same reasons as the ceiling above.
                       @RequestParam(required = false) Integer tokenExpiryGraceMinutes,
                       @RequestParam(required = false) Boolean tokenExpiryLockEnabled,
                       @RequestParam(value = "_tokenExpiryLockEnabled", required = false)
                       String tokenExpiryLockSubmitted,
                       // V57 — rounds of history on the asset card. Optional: a stale page keeps it.
                       @RequestParam(required = false) Integer assetCardRecentRounds,
                       // V66 — how far back «more history» reaches. Optional for the same reason.
                       @RequestParam(required = false) Integer assetCardHistoryMaxRounds,
                       // V67 — need types from a reference list; blank is free text, absent keeps it.
                       @RequestParam(required = false) String maintenanceNeedTypeList,
                       // V70 — webhook attempts. Empty clears it; absent (a stale page) keeps it.
                       @RequestParam(required = false) Integer alarmWebhookMaxAttempts,
                       @RequestParam(value = "_alarmWebhookMaxAttempts", required = false)
                       String alarmWebhookMaxAttemptsSubmitted,
                       // V85 — how finely tablets capture. Optional: a stale page keeps them.
                       @RequestParam(required = false) String photoQuality,
                       @RequestParam(required = false) String videoQuality,
                       @RequestParam(required = false) String audioQuality,
                       RedirectAttributes ra) {
        try {
            var captureQuality = new AppSettingsService.CaptureQuality(CaptureQualityLevel.submitted(photoQuality),
                    CaptureQualityLevel.submitted(videoQuality), CaptureQualityLevel.submitted(audioQuality));
            // Checked before anything is written, so an out-of-range retention value cannot leave
            // the page half-saved with the other settings already changed.
            AppSettingsService.validateDeviceRetentionHours(
                    deviceSyncedRetentionHours, deviceUnsyncedRetentionHours);
            AppSettingsService.validateDeviceMaxDataAgeDays(deviceMaxDataAgeDays);
            AppSettingsService.validateSilentTabletHours(silentTabletHours);
            AppSettingsService.validateOfflineSessionLimitHours(offlineSessionLimitHours);
            AppSettingsService.validateTokenExpiryGraceMinutes(tokenExpiryGraceMinutes);
            AppSettingsService.validateAssetCardRecentRounds(assetCardRecentRounds);
            appSettingsService.validateAssetCardHistoryMaxRounds(assetCardHistoryMaxRounds, assetCardRecentRounds);
            needService.validateNeedTypeList(maintenanceNeedTypeList);
            appSettingsService.validateAlarmWebhookMaxAttempts(alarmWebhookMaxAttempts);
            appSettingsService.saveAll(excelExportMaxRows, auditRetentionDays, jwtExpiryMinutes);
            // Saved after the others so a rejected limit does not leave the page reporting
            // success for settings that did land. Both calls validate before writing.
            appSettingsService.saveAttachmentLimits(new AppSettingsService.AttachmentLimits(
                    maxImagesPerField, maxAudiosPerField, maxVideosPerField,
                    maxAudioSeconds, maxVideoSeconds));
            appSettingsService.saveCaptureQuality(captureQuality);
            if (imageAnnotationSubmitted != null) {
                appSettingsService.saveImageAnnotationEnabled(
                        Boolean.TRUE.equals(imageAnnotationEnabled));
            }
            if (nfcStrictSerialMatchSubmitted != null) {
                appSettingsService.saveNfcStrictSerialMatch(
                        Boolean.TRUE.equals(nfcStrictSerialMatch));
            }
            if (nfcManualEntrySubmitted != null) {
                appSettingsService.saveNfcManualEntryEnabled(
                        Boolean.TRUE.equals(nfcManualEntryEnabled));
            }
            if (tabletAssetHistorySubmitted != null) {
                appSettingsService.saveTabletAssetHistoryEnabled(Boolean.TRUE.equals(tabletAssetHistoryEnabled));
            }
            if (tabletDocumentsSubmitted != null) {
                appSettingsService.saveTabletDocumentsEnabled(Boolean.TRUE.equals(tabletDocumentsEnabled));
            }
            if (deviceEnrollmentSubmitted != null) {
                appSettingsService.saveDeviceEnrollmentEnabled(
                        Boolean.TRUE.equals(deviceEnrollmentEnabled));
            }
            appSettingsService.saveDeviceRetentionHours(
                    deviceSyncedRetentionHours, deviceUnsyncedRetentionHours);
            if (deviceUnsyncedPurgeSubmitted != null) {
                appSettingsService.saveDeviceUnsyncedPurgeEnabled(
                        Boolean.TRUE.equals(deviceUnsyncedPurgeEnabled));
            }
            appSettingsService.saveDeviceMaxDataAgeDays(deviceMaxDataAgeDays);
            if (deviceMaxDataAgeSubmitted != null) {
                appSettingsService.saveDeviceMaxDataAgeEnabled(Boolean.TRUE.equals(deviceMaxDataAgeEnabled));
            }
            appSettingsService.saveSilentTabletHours(silentTabletHours);
            appSettingsService.saveOfflineSessionLimitHours(offlineSessionLimitHours);
            if (offlineSessionLimitSubmitted != null) {
                appSettingsService.saveOfflineSessionLimitEnabled(
                        Boolean.TRUE.equals(offlineSessionLimitEnabled));
            }
            appSettingsService.saveTokenExpiryGraceMinutes(tokenExpiryGraceMinutes);
            if (tokenExpiryLockSubmitted != null) {
                appSettingsService.saveTokenExpiryLockEnabled(Boolean.TRUE.equals(tokenExpiryLockEnabled));
            }
            appSettingsService.saveAssetCardRecentRounds(assetCardRecentRounds);
            appSettingsService.saveAssetCardHistoryMaxRounds(assetCardHistoryMaxRounds, assetCardRecentRounds);
            if (maintenanceNeedTypeList != null) {
                appSettingsService.saveMaintenanceNeedTypeList(maintenanceNeedTypeList);
            }
            if (alarmWebhookMaxAttemptsSubmitted != null) {
                appSettingsService.saveAlarmWebhookMaxAttempts(alarmWebhookMaxAttempts);
            }
            ra.addFlashAttribute("successMessage", FaMessages.settingsSaved());
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/settings";
    }

    @PostMapping("/audit-retention/run")
    @PreAuthorize("hasAuthority('POST:/settings/audit-retention/run')")
    public String runAuditRetention(RedirectAttributes ra) {
        try {
            auditRetentionService.startPurge();
            ra.addFlashAttribute("successMessage", FaMessages.auditPurgeStartedBackground());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/settings";
    }

    @PostMapping("/audit-retention/cancel")
    @PreAuthorize("hasAuthority('POST:/settings/audit-retention/cancel')")
    public String cancelAuditRetention(RedirectAttributes ra) {
        try {
            auditRetentionService.requestCancel();
            ra.addFlashAttribute("successMessage", FaMessages.auditPurgeCancelRequested());
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/settings";
    }

    @PostMapping("/attachment-sweep/run")
    @PreAuthorize("hasAuthority('POST:/settings/attachment-sweep/run')")
    public String runAttachmentSweep(RedirectAttributes ra) {
        try {
            attachmentSweepService.startSweep();
            ra.addFlashAttribute("successMessage",
                    "پاکسازی فایل‌های بدون مرجع در پس‌زمینه آغاز شد.");
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/settings";
    }

    @PostMapping("/attachment-sweep/cancel")
    @PreAuthorize("hasAuthority('POST:/settings/attachment-sweep/cancel')")
    public String cancelAttachmentSweep(RedirectAttributes ra) {
        try {
            attachmentSweepService.requestCancel();
            ra.addFlashAttribute("successMessage", "درخواست توقف پاکسازی ثبت شد.");
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(e.getMessage()));
        }
        return "redirect:/settings";
    }

    @GetMapping("/attachment-sweep/status")
    @PreAuthorize("hasAuthority('GET:/settings')")
    @ResponseBody
    public AttachmentSweepProgress attachmentSweepStatus() {
        return attachmentSweepService.getProgress();
    }

    @GetMapping("/audit-retention/status")
    @PreAuthorize("hasAuthority('GET:/settings')")
    @ResponseBody
    public AuditRetentionStatusResponse auditRetentionStatus() {
        return AuditRetentionStatusResponse.from(auditRetentionService.getProgress());
    }
}
