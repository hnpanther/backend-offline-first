package com.hnp.backendofflinefirst.web.support;

import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeedEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A maintenance need's events as the page «تاریخچه» shows them. The need's own steps stay one entry
 * each; every step of one request to another system goes under that request, so a request reads as
 * one thing with its steps instead of the same sentence repeated for each of them.
 *
 * <p>The events carry the request only inside their note ({@code «button → target (درخواست 1a2b3c4d)
 * — …»}, written by the outbound services), so the note is read here. A note of any other shape is
 * shown as it was written: nothing is ever dropped because it could not be parsed.
 */
public final class NeedTimeline {

    /** {@code stateBefore}/{@code stateAfter} only when the need moved; {@code steps} only for a request. */
    public record Entry(String event, String title, String target, String requestId, String icon, String tone, Long at,
                        String actor, String stateBefore, String stateAfter, String note, List<Step> steps) {
        public boolean request() {
            return requestId != null;
        }

        public Step last() {
            return steps.getLast();
        }
    }

    public record Step(String event, String label, String icon, String tone, Long at, String actor, String reporter,
                       String externalId, String detail) {}

    private static final String SYSTEM = "سامانه";
    private static final Pattern REQUEST_NOTE =
            Pattern.compile("(.+) → (.+) \\(درخواست ([0-9a-f]{8})\\)(?: — (.*))?", Pattern.DOTALL);
    private static final Pattern REPORTER = Pattern.compile("^گزارش «(.*?)»(?: — |$)", Pattern.DOTALL);
    private static final Pattern NUMBER = Pattern.compile("^شماره: (.*?)(?: — |$)", Pattern.DOTALL);

    private NeedTimeline() {}

    /** {@code source} is where the need came from, in words; it takes the place of the first event's own note. */
    public static List<Entry> of(List<AssetMaintenanceNeedEvent> events, String source, Map<Long, String> userNames) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (AssetMaintenanceNeedEvent event : events) {
            MaintenanceNeedEventType type = event.getEventType();
            String actor = event.getActorUserId() == null ? SYSTEM : userNames.get(event.getActorUserId());
            Matcher request = type.name().startsWith("ACTION_") && event.getNote() != null
                    ? REQUEST_NOTE.matcher(event.getNote()) : null;
            if (request != null && request.matches()) {
                String id = request.group(3);
                entries.computeIfAbsent("request:" + id, key -> new Entry("REQUEST", request.group(1), request.group(2), id,
                                "bi-send", "info", event.getOccurredAt(), actor, null, null, null, new ArrayList<>()))
                        .steps().add(step(event, actor, request.group(4)));
                continue;
            }
            boolean raised = type == MaintenanceNeedEventType.RAISED;
            boolean moved = event.getStateBefore() != null && event.getStateBefore() != event.getStateAfter();
            entries.put("event:" + entries.size(), new Entry(type.name(), raised ? "ثبت نیاز" : type.labelFa(), null, null,
                    icon(type), tone(type), event.getOccurredAt(), actor,
                    moved ? event.getStateBefore().labelFa() : null, moved ? event.getStateAfter().labelFa() : null,
                    raised && source != null ? source : event.getNote(), List.of()));
        }
        return List.copyOf(entries.values());
    }

    private static Step step(AssetMaintenanceNeedEvent event, String actor, String rest) {
        String reporter = null;
        String number = null;
        String detail = rest == null ? "" : rest;
        Matcher found = REPORTER.matcher(detail);
        if (found.find()) {
            reporter = found.group(1);
            detail = detail.substring(found.end());
        }
        found = NUMBER.matcher(detail);
        if (found.find()) {
            number = found.group(1);
            detail = detail.substring(found.end());
        }
        MaintenanceNeedEventType type = event.getEventType();
        return new Step(type.name(), stepLabel(type), icon(type), tone(type), event.getOccurredAt(), actor, reporter, number,
                detail.isBlank() ? null : inWords(detail));
    }

    /** The two network failures an operator meets, in words; the technical name stays beside them. */
    private static String inWords(String detail) {
        return switch (detail) {
            case "ConnectException" -> "اتصال به سامانهٔ مقصد برقرار نشد (ConnectException)";
            case "HttpTimeoutException", "HttpConnectTimeoutException" ->
                    "سامانهٔ مقصد در زمان تعیین‌شده پاسخ نداد (" + detail + ")";
            default -> detail;
        };
    }

    private static String stepLabel(MaintenanceNeedEventType type) {
        return switch (type) {
            case ACTION_REQUESTED -> "ثبت شد";
            case ACTION_RESENT -> "ارسال دوباره";
            case ACTION_SENT -> "ارسال شد";
            case ACTION_ACCEPTED -> "پذیرفته شد";
            case ACTION_REJECTED -> "رد شد";
            case ACTION_FAILED -> "ناموفق";
            default -> type.labelFa();
        };
    }

    private static String icon(MaintenanceNeedEventType type) {
        return switch (type) {
            case RAISED -> "bi-flag";
            case STARTED -> "bi-play-fill";
            case DONE, ACTION_COMPLETED -> "bi-check2-all";
            case CANCELLED, SOURCE_WITHDRAWN, ACTION_REJECTED -> "bi-x-lg";
            case SOURCE_RESTORED -> "bi-arrow-counterclockwise";
            case ACTION_REQUESTED -> "bi-pencil";
            case ACTION_RESENT -> "bi-arrow-repeat";
            case ACTION_SENT -> "bi-send";
            case ACTION_ACCEPTED -> "bi-check2";
            case ACTION_FAILED -> "bi-exclamation-lg";
        };
    }

    private static String tone(MaintenanceNeedEventType type) {
        return switch (type) {
            case DONE, ACTION_ACCEPTED, ACTION_COMPLETED -> "success";
            case STARTED -> "warning";
            case ACTION_REJECTED, ACTION_FAILED -> "danger";
            case CANCELLED, SOURCE_WITHDRAWN, ACTION_REQUESTED, ACTION_RESENT -> "muted";
            default -> "info";
        };
    }
}
