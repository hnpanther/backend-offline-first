package com.hnp.backendofflinefirst.reporting.service;

import com.hnp.backendofflinefirst.reporting.domain.ParameterType;
import com.hnp.backendofflinefirst.reporting.domain.ReportParameter;
import com.hnp.backendofflinefirst.reporting.query.ReportRunner.Bound;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns what a reader chose into bound values. A date is a plant day: {@code DATE_FROM} is its first
 * instant and {@code DATE_TO} the first instant after it, so «{@code >= :from AND < :to}» holds both
 * days whole. A {@code UNIT} parameter named {@code unit} also gives {@code :unit_ids}, the unit with
 * every unit under it.
 */
@Component
@RequiredArgsConstructor
public class ReportFilters {

    /** Filled by the server and never by the reader. */
    public static final String CURRENT_USER = "current_user_id";
    private static final String UNIT_LIST = "_ids";
    private static final Pattern RELATIVE = Pattern.compile("(today|month|year)(?:-(\\d{1,4}))?");

    private final DateUtils dates;
    private final JdbcTemplate jdbc;

    /** Names the author need not define: the server knows them. */
    public static boolean provided(String name, List<ReportParameter> parameters) {
        return CURRENT_USER.equals(name) || parameters.stream()
                .anyMatch(parameter -> parameter.type() == ParameterType.UNIT && name.equals(parameter.name() + UNIT_LIST));
    }

    /**
     * What each filter starts with: the reader's value, or the stored default when the form was not
     * sent yet. An emptied field stays empty.
     */
    public Map<String, String> filled(List<ReportParameter> parameters, Map<String, String> chosen, boolean sent) {
        Map<String, String> filled = new LinkedHashMap<>();
        for (ReportParameter parameter : parameters) {
            String value = chosen.get(parameter.name());
            if (value == null && !sent) {
                value = start(parameter);
            }
            filled.put(parameter.name(), value == null ? "" : value.trim());
        }
        return filled;
    }

    /** @throws IllegalArgumentException naming the filter, in Persian */
    public Map<String, Bound> bind(List<ReportParameter> parameters, Map<String, String> filled) {
        Map<String, Bound> bound = new LinkedHashMap<>();
        for (ReportParameter parameter : parameters) {
            String text = filled.getOrDefault(parameter.name(), "").trim();
            if (text.isEmpty() && parameter.required()) {
                throw new IllegalArgumentException("«" + parameter.label() + "» را پر کنید.");
            }
            Object value = text.isEmpty() ? null : value(parameter, text);
            bound.put(parameter.name(), new Bound(parameter.type().sqlType(), value));
            if (parameter.type() == ParameterType.UNIT) {
                bound.put(parameter.name() + UNIT_LIST, new Bound("bigint[]", value == null ? null : withChildren((Long) value)));
            }
        }
        bound.put(CURRENT_USER, new Bound("bigint", SecurityUtils.currentUserId()));
        return bound;
    }

    private Object value(ReportParameter parameter, String text) {
        try {
            return switch (parameter.type()) {
                case DATE_FROM -> Instant.ofEpochMilli(day(text).atStartOfDay(DateUtils.TEHRAN).toInstant().toEpochMilli());
                case DATE_TO -> day(text).plusDays(1).atStartOfDay(DateUtils.TEHRAN).toInstant();
                case NUMBER -> new BigDecimal(PersianSearchNormalizer.latinDigits(text).replace('٫', '.'));
                case BOOLEAN -> Boolean.valueOf(text);
                case CHOICE -> {
                    if (!parameter.options().contains(text)) {
                        throw new IllegalArgumentException();
                    }
                    yield text;
                }
                case TEXT -> text.length() > 500 ? text.substring(0, 500) : text;
                default -> Long.valueOf(PersianSearchNormalizer.latinDigits(text));
            };
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("مقدار «" + parameter.label() + "» درست نیست.");
        }
    }

    /** The plant day of the panel's date field ({@code yyyy-MM-ddTHH:mm}, its hour is not used) or of a relative date. */
    private LocalDate day(String text) {
        LocalDate relative = relative(text);
        if (relative != null) {
            return relative;
        }
        Long at = dates.parseInput(text);
        if (at == null) {
            throw new IllegalArgumentException(text);
        }
        return Instant.ofEpochMilli(at).atZone(DateUtils.TEHRAN).toLocalDate();
    }

    /** {@code today}, {@code today-30}, {@code month} (its first day), {@code month-1}, {@code year}; else as written. */
    String start(ReportParameter parameter) {
        String text = parameter.defaultValue();
        if (text == null || parameter.type() != ParameterType.DATE_FROM && parameter.type() != ParameterType.DATE_TO) {
            return text;
        }
        LocalDate day = relative(text);
        return day == null ? text : day + "T00:00";
    }

    private static LocalDate relative(String text) {
        Matcher relative = RELATIVE.matcher(text.trim());
        if (!relative.matches()) {
            return null;
        }
        long back = relative.group(2) == null ? 0 : Long.parseLong(relative.group(2));
        LocalDate today = LocalDate.now(DateUtils.TEHRAN);
        return switch (relative.group(1)) {
            case "today" -> today.minusDays(back);
            case "month" -> firstOfMonth(today, back);
            default -> firstOfMonth(today, back * 12 + jalaliMonth(today) - 1);
        };
    }

    private static LocalDate firstOfMonth(LocalDate day, long monthsBack) {
        LocalDate first = day.minusDays(jalaliDay(day) - 1L);
        for (long i = 0; i < monthsBack; i++) {
            LocalDate last = first.minusDays(1);
            first = last.minusDays(jalaliDay(last) - 1L);
        }
        return first;
    }

    private static String jalali(LocalDate day) {
        return DateUtils.jalaliDate(day.atTime(12, 0).atZone(DateUtils.TEHRAN).toInstant().toEpochMilli());
    }

    private static int jalaliDay(LocalDate day) {
        return Integer.parseInt(jalali(day).split("/")[2]);
    }

    private static int jalaliMonth(LocalDate day) {
        return Integer.parseInt(jalali(day).split("/")[1]);
    }

    private String shownDay(String text) {
        try {
            return jalali(day(text));
        } catch (RuntimeException e) {
            return text;
        }
    }

    private List<Long> withChildren(Long unit) {
        return jdbc.queryForList("""
                WITH RECURSIVE tree AS (SELECT CAST(? AS bigint) AS id
                    UNION SELECT u.id FROM operational_units u JOIN tree t ON u.parent_id = t.id)
                SELECT id FROM tree""", Long.class, unit);
    }

    /** For the page's line of chosen filters and for the run log: what the reader sees, not ids alone. */
    public Map<String, String> shown(List<ReportParameter> parameters, Map<String, String> filled, Map<String, String> pickedLabels) {
        Map<String, String> shown = new LinkedHashMap<>();
        for (ReportParameter parameter : parameters) {
            String value = filled.getOrDefault(parameter.name(), "");
            if (!value.isBlank()) {
                shown.put(parameter.label(), switch (parameter.type()) {
                    case BOOLEAN -> "true".equals(value) ? "بله" : "خیر";
                    case DATE_FROM, DATE_TO -> shownDay(value);
                    default -> pickedLabels.getOrDefault(parameter.name(), value);
                });
            }
        }
        return shown;
    }
}
