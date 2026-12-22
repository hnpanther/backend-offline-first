package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.repository.ApiSessionRepository;
import com.hnp.backendofflinefirst.security.JwtService;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.DeviceDataPurgeService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * A tablet's report of the rounds it holds whose readings the server has received in no form at
 * all — neither applied nor kept for review (V25).
 *
 * <p>Why the server wants to know: with the purge of undelivered rounds off by default (V24),
 * those rounds stay on the tablet until they are delivered, and nothing else tells a supervisor
 * that a tablet in the field is holding a week of readings nobody has seen. The number is shown
 * per mobile session on «نشست‌های اپ موبایل».
 *
 * <p>It is the device's own word and changes nothing on the server but three columns of the
 * caller's own session row — which session is taken from the verified token, never from the body.
 *
 * <p>{@code /purges} (V77) is the same tablet's report of undelivered work it removed under the
 * data-age ceiling; {@link DeviceDataPurgeService} stores it.
 */
@RestController
@RequestMapping("/api/sync")
@RequiredArgsConstructor
public class SyncBacklogController {

    /** A sanity rail, not a target: no tablet holds anywhere near this many rounds. */
    static final int MAX_REPORTED_COUNT = 100_000;

    private final ApiSessionRepository apiSessionRepository;
    private final JwtService jwtService;
    private final DeviceDataPurgeService purgeService;

    @Data
    public static class BacklogReport {
        private Integer undeliveredCount;
        private Inventory inventory;
        /** Device time the oldest of those rounds was last worked on; null when there are none. */
        private Long oldestUndeliveredAt;
        /** The app build sending this (V52); absent from an older build. */
        private String appVersion;
    }

    /** A build name: letters, digits and {@code . _ + : -}, at most 64 characters. */
    private static final java.util.regex.Pattern APP_VERSION = java.util.regex.Pattern.compile("[A-Za-z0-9._+:-]{1,64}");

    /**
     * The reported build, or null when none was sent. Anything else is refused rather than stored,
     * because it is shown on an administrator's page.
     */
    static String appVersionOf(String reported) {
        if (reported == null || reported.isBlank()) return null;
        String trimmed = reported.trim();
        if (!APP_VERSION.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid backlog report.");
        }
        return trimmed;
    }

    public record Inventory(Integer rounds, Integer archives, Integer forms, Integer nfc, Integer files, Integer editors) {
        String displayCounts() {
            for (Integer count : new Integer[]{rounds, archives, forms, nfc, files, editors}) {
                if (count == null || count < 0 || count > MAX_REPORTED_COUNT)
                    throw new IllegalArgumentException("Invalid backlog report.");
            }
            return rounds + " / " + archives + " / " + forms + " / " + nfc + " / " + files + " / " + editors;
        }
    }

    @PostMapping("/backlog")
    @PreAuthorize("hasAuthority('POST:/api/sync/backlog')")
    @Transactional
    public ResponseEntity<Void> report(
            @RequestBody BacklogReport body,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (body == null || body.getUndeliveredCount() == null
                || body.getUndeliveredCount() < 0 || body.getUndeliveredCount() > MAX_REPORTED_COUNT) {
            throw new IllegalArgumentException("Invalid backlog report.");
        }
        String jti = jtiOf(authorization);
        if (jti == null) {
            // Only a mobile session has a row to write to; nothing else can report.
            return ResponseEntity.noContent().build();
        }
        Long oldest = body.getUndeliveredCount() == 0 ? null : body.getOldestUndeliveredAt();
        String inventory = body.getInventory() == null ? null : body.getInventory().displayCounts();
        apiSessionRepository.recordBacklog(jti, SecurityUtils.currentUserId(),
                body.getUndeliveredCount(), oldest, inventory, appVersionOf(body.getAppVersion()),
                System.currentTimeMillis());
        return ResponseEntity.noContent().build();
    }

    /** What the tablet removed under the data-age ceiling (V77); at most 100 rows a request. */
    @Data
    public static class PurgeReport {
        private List<DeviceDataPurgeService.Item> items;
        private String appVersion;
    }

    /**
     * Stores the report. Any 2xx lets the tablet drop its copy, so the rows are committed before the
     * answer; a row sent again is recognised by its {@code clientId} and stored once.
     */
    @PostMapping("/purges")
    @PreAuthorize("hasAuthority('POST:/api/sync/purges')")
    public ResponseEntity<Void> reportPurges(
            @RequestBody PurgeReport body,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        purgeService.record(body.getItems(), appVersionOf(body.getAppVersion()), jtiOf(authorization),
                SecurityUtils.currentUserId(), System.currentTimeMillis());
        return ResponseEntity.noContent().build();
    }

    /** The session named by the verified token, never by the body; null when there is none. */
    private String jtiOf(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        return jwtService.verify(authorization.substring("Bearer ".length()).trim())
                .map(JwtService.VerifiedToken::jti)
                .orElse(null);
    }
}
