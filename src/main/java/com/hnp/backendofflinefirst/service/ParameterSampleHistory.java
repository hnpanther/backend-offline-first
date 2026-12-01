package com.hnp.backendofflinefirst.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The previous accepted number for one asset and one parameter.
 *
 * <p>Accepted means a finished log sheet ({@code SUBMITTED} or {@code APPROVED}) or an active
 * form-line sample. A draft, a void and a reopened filing are not samples. When this reading's
 * time is known, only a sample strictly earlier than that time counts, so a round delivered
 * late is compared with what was true before it, not with a later round already stored.
 */
@Service
@RequiredArgsConstructor
public class ParameterSampleHistory {

    private static final int MAX_DISPLAY_CHARS = 180;

    private final LogSheetEntryRepository entryRepository;
    private final FormParameterReadingRepository formReadings;
    private final DateUtils dateUtils;
    private final ObjectMapper objectMapper;

    /**
     * @param beforeExclusive compare only with samples taken strictly before this instant;
     *                        {@link Long#MAX_VALUE} means the newest other sample
     * @param excludeEntryId the entry being written, so a resubmit is not its own previous
     * @param excludeSubmissionId the filing being written, for the same reason
     * @return null when there is no earlier numeric sample
     */
    public Double previousNumber(Long assetId, String key, long beforeExclusive,
                                 Long excludeEntryId, Long excludeSubmissionId) {
        if (assetId == null || key == null || key.isBlank()) {
            return null;
        }
        Sample sheet = sheetSample(entryRepository.findPreviousAcceptedNumber(
                assetId, key, beforeExclusive, excludeEntryId == null ? -1L : excludeEntryId));
        Sample form = formSample(formReadings.findPreviousNumber(
                assetId, key, beforeExclusive,
                excludeSubmissionId == null ? -1L : excludeSubmissionId));
        Sample chosen = later(sheet, form);
        return chosen == null ? null : chosen.number;
    }

    /**
     * The previous accepted reading of every simple parameter on these assets, formatted for
     * display: the value, then the Jalali time. The same sample {@link #previousNumber} uses —
     * a finished round or an active form-line sample, and the later of the two wins.
     *
     * <p>The round side is the last thirty finished rounds of each asset. A parameter not
     * answered in that window is omitted. The form side is exact. {@code excludeSheetId} drops
     * the round being shown, so its own answer is not described as the previous one.
     * Media, location and signature values are omitted.
     *
     * @return asset id to field key to display text; empty when there is nothing to show
     */
    public Map<Long, Map<String, String>> displayByAsset(Collection<Long> assetIds,
                                                         long beforeExclusive,
                                                         Long excludeSheetId) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = assetIds.stream().filter(id -> id != null).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        long excluded = excludeSheetId == null ? -1L : excludeSheetId;
        Map<Long, Map<String, Held>> held = new LinkedHashMap<>();
        for (Object[] row : entryRepository.findRecentAcceptedAnswers(ids, beforeExclusive, excluded)) {
            accept(held, longOf(row, 0), textOf(row, 1), shown(textOf(row, 2), null), longOf(row, 3));
        }
        for (Object[] row : formReadings.findLatestActiveForAssets(ids, beforeExclusive)) {
            Double numeric = row.length > 3 && row[3] instanceof Number number ? finite(number.doubleValue()) : null;
            accept(held, longOf(row, 0), textOf(row, 1), shown(textOf(row, 2), numeric), longOf(row, 4));
        }
        if (held.isEmpty()) {
            return Map.of();
        }
        Map<Long, Map<String, String>> out = new LinkedHashMap<>();
        for (var asset : held.entrySet()) {
            Map<String, String> fields = new LinkedHashMap<>();
            for (var field : asset.getValue().entrySet()) {
                fields.put(field.getKey(), field.getValue().text + " · " + dateUtils.format(field.getValue().readAt));
            }
            out.put(asset.getKey(), fields);
        }
        return out;
    }

    /**
     * A number, a choice, or a lookup label. An attachment, a location, a signature or a line
     * group is not a previous reading an operator can glance at, so those come back null.
     */
    static String readingText(String raw, Double numeric) {
        if (numeric != null && Double.isFinite(numeric)) {
            return plain(numeric);
        }
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equals(trimmed) || trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return null;
        }
        if (trimmed.matches("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")) {
            try {
                return plain(Double.parseDouble(trimmed));
            } catch (NumberFormatException ex) {
                return cap(trimmed);
            }
        }
        return cap(trimmed);
    }

    private String shown(String raw, Double numeric) {
        if (numeric == null && raw != null) {
            String trimmed = raw.trim();
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                return structuredText(trimmed);
            }
        }
        return readingText(raw, numeric);
    }

    private void accept(Map<Long, Map<String, Held>> held, Long assetId, String key, String text, Long readAt) {
        if (assetId == null || key == null || key.isBlank() || text == null || text.isBlank() || readAt == null) {
            return;
        }
        Map<String, Held> fields = held.computeIfAbsent(assetId, id -> new LinkedHashMap<>());
        String folded = key.toLowerCase(Locale.ROOT);
        String existingKey = null;
        Held existing = null;
        for (var entry : fields.entrySet()) {
            if (entry.getKey().toLowerCase(Locale.ROOT).equals(folded)) {
                existingKey = entry.getKey();
                existing = entry.getValue();
                break;
            }
        }
        if (existing != null && existing.readAt >= readAt) {
            return;
        }
        if (existingKey != null && !existingKey.equals(key)) {
            fields.remove(existingKey);
        }
        fields.put(key, new Held(text, readAt));
    }

    private String structuredText(String trimmed) {
        try {
            return structuredText(objectMapper.readTree(trimmed));
        } catch (Exception ex) {
            return trimmed.startsWith("[") ? cap(trimmed) : null;
        }
    }

    private static String structuredText(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isArray()) {
            if (node.isEmpty() || !node.get(0).isValueNode()) {
                return null;
            }
            StringBuilder joined = new StringBuilder();
            for (JsonNode item : node) {
                if (!item.isValueNode() || item.isNull()) {
                    continue;
                }
                if (!joined.isEmpty()) {
                    joined.append("، ");
                }
                joined.append(item.asText());
            }
            return joined.isEmpty() ? null : cap(joined.toString());
        }
        if (!node.isObject()) {
            return null;
        }
        if (node.has("ids") || node.has("latitude") || node.has("hash") || node.has("strokes")) {
            return null;
        }
        JsonNode label = node.get("label");
        if (label != null && label.isTextual() && !label.asText().isBlank()) {
            return cap(label.asText().trim());
        }
        return null;
    }

    private static String plain(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static String cap(String text) {
        if (text.length() <= MAX_DISPLAY_CHARS) {
            return text;
        }
        return text.substring(0, MAX_DISPLAY_CHARS) + "…";
    }

    private static Long longOf(Object[] row, int index) {
        if (row == null || index >= row.length || !(row[index] instanceof Number number)) {
            return null;
        }
        return number.longValue();
    }

    private static String textOf(Object[] row, int index) {
        if (row == null || index >= row.length || row[index] == null) {
            return null;
        }
        return row[index].toString();
    }

    private record Held(String text, long readAt) {}

    /** Sheet row: value text, completed-at. */
    private static Sample sheetSample(List<Object[]> rows) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null || rows.get(0).length < 2) {
            return null;
        }
        Object[] row = rows.get(0);
        Double number = parse(row[0]);
        if (number == null || !(row[1] instanceof Number at)) {
            return null;
        }
        return new Sample(number, at.longValue());
    }

    /** Form row: value text, numeric value, read-at. The numeric column wins when it is set. */
    private static Sample formSample(List<Object[]> rows) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null || rows.get(0).length < 3) {
            return null;
        }
        Object[] row = rows.get(0);
        Double number = row[1] instanceof Number numeric ? finite(numeric.doubleValue()) : parse(row[0]);
        if (number == null || !(row[2] instanceof Number at)) {
            return null;
        }
        return new Sample(number, at.longValue());
    }

    private static Sample later(Sample left, Sample right) {
        if (left == null) {
            return right;
        }
        if (right == null) {
            return left;
        }
        return right.readAt > left.readAt ? right : left;
    }

    private static Double parse(Object raw) {
        if (raw instanceof Number number) {
            return finite(number.doubleValue());
        }
        if (raw == null) {
            return null;
        }
        try {
            return finite(Double.parseDouble(raw.toString().trim()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Double finite(double value) {
        return Double.isFinite(value) ? value : null;
    }

    private record Sample(double number, long readAt) {}
}
