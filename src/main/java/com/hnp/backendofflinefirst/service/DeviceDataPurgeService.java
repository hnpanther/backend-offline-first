package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.DeviceDataPurgeKind;
import com.hnp.backendofflinefirst.entity.ApiSession;
import com.hnp.backendofflinefirst.entity.DeviceDataPurge;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.ApiSessionRepository;
import com.hnp.backendofflinefirst.repository.DeviceDataPurgeRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What tablets removed under the data-age ceiling (V77): stores a tablet's report and lists it.
 *
 * <p>A report changes no round, form or file. It is the tablet's own word, so every value is bounded
 * here, and which session, device and user reported it is read from the verified token.
 */
@Service
@RequiredArgsConstructor
public class DeviceDataPurgeService {

    /** Rows in one request; the tablet sends the rest in the next ones. */
    public static final int MAX_ITEMS = 100;
    /**
     * Rows one user may add in a day (issue R-54). A tablet keeps at most 500 waiting, so this is four
     * full tablets; past it the answer is 429, and a tablet keeps its rows and asks again later.
     */
    public static final int MAX_DAILY_ITEMS = 2_000;
    private static final long DAY_MS = 86_400_000L;
    static final int MAX_TITLE = 255;
    static final int MAX_FILES = 100_000;
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");
    private static final String INVALID = "Invalid data purge report.";

    private final DeviceDataPurgeRepository purgeRepository;
    private final ApiSessionRepository apiSessionRepository;
    private final UserRepository userRepository;
    private final JdbcTemplate jdbc;

    /** Thrown past {@link #MAX_DAILY_ITEMS}; answered 429. */
    public static final class TooManyReportsException extends RuntimeException {
        public static final String CODE = "DATA_PURGE_LIMITED";

        TooManyReportsException() {
            super("Too many data purge reports in one day. Try again later.");
        }
    }

    /** One reported row, as the tablet sends it. Ids that are not numbers never reach here. */
    public record Item(String clientId, String kind, Long logSheetId, Long formSubmissionId, String title,
                       Integer fileCount, Long ownerUserId, Long lastActivityAt, Long purgedAt) {
    }

    /**
     * Stores the rows not stored before. All of them are checked before the first is written.
     *
     * @return how many were new
     */
    @Transactional
    public int record(List<Item> items, String appVersion, String jti, Long reporterUserId, long now) {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS) {
            throw new IllegalArgumentException(INVALID);
        }
        items.forEach(DeviceDataPurgeService::validate);

        ApiSession session = apiSessionRepository.findByJti(jti)
                .filter(s -> Objects.equals(s.getUserId(), reporterUserId))
                .orElseThrow(() -> new IllegalArgumentException(INVALID));
        Set<Long> ownerIds = items.stream().map(Item::ownerUserId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> names = userRepository.findAllById(ownerIds).stream()
                .collect(Collectors.toMap(User::getId, User::getUsername));

        Set<String> stored = new HashSet<>(purgeRepository.findStoredClientIds(
                items.stream().map(Item::clientId).toList()));
        // In one order for every request, so two that carry the same rows wait for each other and never
        // deadlock.
        List<Item> fresh = items.stream().filter(item -> stored.add(item.clientId()))
                .sorted(Comparator.comparing(Item::clientId)).toList();
        if (fresh.isEmpty()) {
            return 0;
        }
        if (purgeRepository.countByReportedByUserIdAndReceivedAtGreaterThan(reporterUserId, now - DAY_MS) >= MAX_DAILY_ITEMS) {
            throw new TooManyReportsException();
        }
        int added = 0;
        for (Item item : fresh) {
            // The same report sent twice at once passes the check above in both requests; the second
            // stores nothing and is answered like any repeat (issue R-55).
            added += jdbc.update("""
                    INSERT INTO device_data_purges (client_id, kind, log_sheet_id, form_submission_id, title, file_count,
                        owner_user_id, owner_username, last_activity_at, purged_at, received_at,
                        reported_by_user_id, reported_by_username, device_id, device_label, app_version)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (client_id) DO NOTHING
                    """, item.clientId(), item.kind(), item.logSheetId(), item.formSubmissionId(), title(item.title()),
                    item.fileCount() == null ? 0 : item.fileCount(), item.ownerUserId(),
                    item.ownerUserId() == null ? null : names.get(item.ownerUserId()), item.lastActivityAt(),
                    item.purgedAt(), now, reporterUserId, session.getUsername(), session.getDeviceId(),
                    session.getDeviceLabel(), appVersion);
        }
        return added;
    }

    private static void validate(Item item) {
        boolean valid = item != null
                && item.clientId() != null && CLIENT_ID.matcher(item.clientId()).matches()
                && item.kind() != null && kindOf(item.kind()) != null
                && item.purgedAt() != null && item.purgedAt() > 0
                && (item.lastActivityAt() == null || item.lastActivityAt() > 0)
                && (item.fileCount() == null || (item.fileCount() >= 0 && item.fileCount() <= MAX_FILES));
        if (!valid) {
            throw new IllegalArgumentException(INVALID);
        }
    }

    /** Shortened rather than refused: a long title must not keep the whole report on the tablet. */
    private static String title(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.replace("\u0000", "").trim();
        return trimmed.length() <= MAX_TITLE ? trimmed : trimmed.substring(0, MAX_TITLE - 1) + "…";
    }

    /** The kind of that name, or null. */
    public static DeviceDataPurgeKind kindOf(String name) {
        for (DeviceDataPurgeKind kind : DeviceDataPurgeKind.values()) {
            if (kind.name().equals(name)) {
                return kind;
            }
        }
        return null;
    }

    /** The panel's list; a null kind means every kind. */
    @Transactional(readOnly = true)
    public Page<DeviceDataPurge> list(String q, DeviceDataPurgeKind kind, Pageable pageable) {
        Set<DeviceDataPurgeKind> kinds = kind == null
                ? EnumSet.allOf(DeviceDataPurgeKind.class) : EnumSet.of(kind);
        return purgeRepository.search(q == null ? "" : q.trim(), kinds, pageable);
    }
}
