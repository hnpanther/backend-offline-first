package com.hnp.backendofflinefirst.dto;

import com.hnp.backendofflinefirst.domain.CaptureQualityLevel;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Set;

// RequiredLookup is nested on LogSheetContextDto and reused for form leases.

/**
 * Lightweight mobile bootstrap payload: user context and accessible operational
 * units only — no plant hierarchy or asset registry.
 */
@Data
@Builder
public class BootstrapResponse {
    private Long serverTime;
    private Long userId;
    private List<OperationalUnit> operationalUnits;
    private Set<Long> accessibleUnitIds;
    private Set<Long> supervisorScopeUnitIds;
    private Long primaryUnitId;
    /**
     * Attachment ceilings, so a tablet enforces the same rules as the server.
     *
     * <p>Carried on bootstrap rather than fetched separately because bootstrap is the one call
     * the app already makes on every reconnect — which is exactly when a limit an administrator
     * changed in the panel should take effect on the device. The device never edits these.
     */
    private AttachmentLimitsDto attachmentLimits;
    /** How finely the tablet captures new media (V85). Additive: without it a tablet keeps what it has. */
    private CaptureQualityDto captureQuality;
    /**
     * Policies the tablet must follow but does not own, carried on the same call and for the
     * same reason as the ceilings above: bootstrap runs on every reconnect, so a rule changed
     * centrally takes effect without anyone touching a device.
     *
     * <p>Kept separate from {@code attachmentLimits} because these are not ceilings — reading
     * "how many photos may I attach" and "must a scan verify the chip serial" as one object
     * invites the next change to land in the wrong half.
     */
    private MobilePolicyDto mobilePolicy;
    /**
     * What this user's tablet shows (V83): the site's switch and the user's capability already
     * combined, so the tablet applies an answer rather than a rule, and a role changed since the
     * sign-in counts. Additive: a tablet that never receives it shows both, as before.
     */
    private TabletVisibilityDto tabletVisibility;

    /**
     * How long the tablet keeps its own copy of a round (roadmap §41). Carried on bootstrap for
     * the same reason as the two blocks above, and kept in a block of its own because it is
     * neither a ceiling nor a scanning rule: it governs the device's local purge and nothing
     * else. Additive — an older PWA ignores it, and a newer PWA that never receives it keeps the
     * constants it shipped with.
     */
    private DeviceRetentionDto deviceRetention;
    /**
     * How long a signed-in tablet may keep working without any answer from the server before it
     * locks and asks for the password again (V28). Additive: an older PWA ignores it, and a newer
     * one that never receives it never locks.
     */
    private OfflineSessionDto offlineSession;
    /**
     * Reference lists needed by every ad-hoc form this user may FILL (V29). Additive — older
     * PWAs ignore it; the tablet still fetches items via {@code GET /api/lookups/{code}/items}
     * under the same lease rules as round lookups.
     */
    private List<LogSheetContextDto.RequiredLookup> requiredFormLookups;

    /**
     * The reasons for «نتوانستم انجام دهم» and «پایان ناتمام با دلیل» (V79). A tablet that receives
     * none — an older server — does not offer either.
     */
    private List<com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos.ReasonOption> excuseReasons;

    @Data
    @Builder
    public static class TabletVisibilityDto {
        /** Past rounds and filings of an asset, «سوابق بیشتر», and a field's previous reading. */
        private boolean assetHistory;
        /** Reference documents of a template, an asset, a class or a form. */
        private boolean documents;
    }

    @Data
    @Builder
    public static class OfflineSessionDto {
        /** Off = never lock for lack of contact; off is the default. */
        private boolean limitEnabled;
        /** Hours since the server last answered this session. 8–720. */
        private int limitHours;
        /**
         * V55 (issue R-13): also lock once the sign-in token has expired, online or not. Additive:
         * a tablet that does not know the field never locks for it. Off by default.
         */
        private boolean endAtTokenExpiry;
        /** Minutes past the token's {@code expiresAt} before that lock lands. 0–720. */
        private int tokenGraceMinutes;
    }

    @Data
    @Builder
    public static class DeviceRetentionDto {
        /**
         * How long a <b>synced</b> record the server accepted stays on the tablet as history.
         * Applies to finished log sheets <em>and</em> submitted/approved/voided form submissions
         * (same policy family; no separate form keys). 1–720.
         */
        private int syncedRetentionHours;
        /**
         * Whether a record that never reached the server (refused, or a draft past its deadline)
         * is ever purged automatically. Off = never, and off is the default. Same rule for
         * undelivered form drafts as for undelivered rounds.
         */
        private boolean unsyncedPurgeEnabled;
        /** Used only when {@code unsyncedPurgeEnabled} is on. 72–8760. */
        private int unsyncedRetentionHours;
        /**
         * V77: whether the tablet removes everything older than {@code maxDataAgeDays}, work the
         * server never received included. Additive: a tablet that does not know it removes nothing
         * for it, and one that never receives it treats it as off.
         */
        private boolean maxDataAgeEnabled;
        /** Days since the work was last touched. 7–365; used only when the switch is on. */
        private int maxDataAgeDays;
    }

    public record CaptureQualityDto(CaptureQualityLevel photo, CaptureQualityLevel video, CaptureQualityLevel audio) {
    }

    @Data
    @Builder
    public static class AttachmentLimitsDto {
        private int maxImagesPerField;
        private int maxAudiosPerField;
        private int maxVideosPerField;
        private int maxAudioSeconds;
        private int maxVideoSeconds;
    }

    @Data
    @Builder
    public static class MobilePolicyDto {
        /** Admin-editable in the Settings page. Off returns tablets to plain photo capture. */
        private boolean imageAnnotationEnabled;
        /**
         * Property-backed ({@code app.nfc.strict-serial-match}), never admin-editable — see the
         * reasoning next to that property. The device mirrors it and no longer decides for itself.
         */
        private boolean nfcStrictSerialMatch;
        /**
         * Whether typing a tag id by hand is available at all, site-wide.
         *
         * <p>An **AND** with the operator's own permission, never an OR: off means nobody may type
         * a tag however privileged, and the asset must be scanned or opened through an NFC fault
         * report. The device cannot decide this for itself — that is the point of carrying it here.
         */
        private boolean nfcManualEntryEnabled;
    }
}
