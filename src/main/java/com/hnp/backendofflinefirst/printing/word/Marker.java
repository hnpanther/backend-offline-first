package com.hnp.backendofflinefirst.printing.word;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One {@code {{…}}} of a Word template. A closed grammar, not a template language: a name, at most one
 * property from a fixed list, and at most one argument. Nothing is evaluated.
 *
 * <pre>
 *   {{form.reporter}}  {{round.unit}}  {{org.name}}   a fact of the record
 *   {{Pressure}}  {{Pressure.label}}  {{Status.is:گرم}}  {{Photo.image:6}}  {{sign.signer}}
 *   {{Parts.name}}                                     a column of a repeating group: the row repeats
 *   {{asset.name}}  with {{Pressure}} beside it        the row repeats once per asset
 *   {{question.label}} {{question.value}}              the row repeats once per question
 *   {{reading.asset}} {{reading.label}} {{reading.value}}   … once per reading of every asset
 *   {{#}}  {{rows:10}}  {{assets:پمپ}}                 row number, least rows, only this class
 * </pre>
 */
public record Marker(Scope scope, String name, String column, String property, String argument) {

    public enum Scope { FACT, ANSWER, DOTTED, ASSET, QUESTION, READING, ROW_NUMBER, LEAST_ROWS, CLASS_FILTER }

    public static final Pattern IN_TEXT = Pattern.compile("\\{\\{([^{}]{1,300})}}");

    static final Set<String> FACT_PREFIXES = Set.of("form", "round", "org", "print", "document");
    static final Set<String> ASSET_COLUMNS = Set.of("name", "code", "position", "class", "status", "operator");
    static final Set<String> QUESTION_COLUMNS = Set.of("label", "value", "unit", "status");
    static final Set<String> READING_COLUMNS = Set.of("asset", "code", "class", "label", "value", "unit", "status");
    static final Set<String> PROPERTIES = Set.of("value", "label", "unit", "status", "is", "image", "signer", "signedat", "check");

    /** Marks Word inserts around right-to-left text, and the joiners a Persian keyboard leaves behind. */
    private static final Pattern INVISIBLE = Pattern.compile("[\\u200B\\u200D-\\u200F\\u202A-\\u202E\\u2060\\u2066-\\u2069\\uFEFF\\u00AD]");

    /** @param round whether the record is a log sheet: {@code asset.} and {@code reading.} exist only there */
    public static Marker parse(String inside, boolean round) {
        String text = clean(inside);
        if (text.equals("#")) {
            return new Marker(Scope.ROW_NUMBER, "#", null, null, null);
        }
        int colon = text.indexOf(':');
        String name = colon < 0 ? text : text.substring(0, colon).trim();
        String argument = colon < 0 ? null : text.substring(colon + 1).trim();
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.equals("rows") && argument != null) {
            return new Marker(Scope.LEAST_ROWS, "rows", null, null, argument);
        }
        if (round && lower.equals("assets") && argument != null) {
            return new Marker(Scope.CLASS_FILTER, "assets", null, null, argument);
        }
        int dot = name.indexOf('.');
        if (dot > 0) {
            String head = lower.substring(0, dot);
            String tail = lower.substring(dot + 1).trim();
            if (FACT_PREFIXES.contains(head)) {
                return new Marker(Scope.FACT, head + "." + tail, null, null, argument);
            }
            if (round && head.equals("asset") && ASSET_COLUMNS.contains(tail)) {
                return new Marker(Scope.ASSET, "asset", tail, null, argument);
            }
            if (head.equals("question") && QUESTION_COLUMNS.contains(tail)) {
                return new Marker(Scope.QUESTION, "question", tail, null, argument);
            }
            if (round && head.equals("reading") && READING_COLUMNS.contains(tail)) {
                return new Marker(Scope.READING, "reading", tail, null, argument);
            }
            int last = name.lastIndexOf('.');
            String property = lower.substring(last + 1).trim();
            String before = name.substring(0, last).trim();
            if (PROPERTIES.contains(property) && !before.isEmpty()) {
                int inner = before.indexOf('.');
                return inner > 0
                        ? new Marker(Scope.DOTTED, before.substring(0, inner).trim(), before.substring(inner + 1).trim(), property, argument)
                        : new Marker(Scope.ANSWER, before, null, property, argument);
            }
            return new Marker(Scope.DOTTED, name.substring(0, dot).trim(), name.substring(dot + 1).trim(), null, argument);
        }
        return new Marker(Scope.ANSWER, name, null, null, argument);
    }

    static String clean(String raw) {
        String text = INVISIBLE.matcher(raw).replaceAll("").replace('\u00A0', ' ').trim();
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            out.append(c >= '۰' && c <= '۹' ? (char) (c - '۰' + '0') : c >= '٠' && c <= '٩' ? (char) (c - '٠' + '0') : c);
        }
        return out.toString();
    }

    /** The argument as centimetres, or {@code fallback}; a width no page holds is refused at upload. */
    double centimetres(double fallback) {
        if (argument == null) {
            return fallback;
        }
        Matcher number = Pattern.compile("^(\\d{1,2}(?:[./]\\d)?)\\s*(?:cm|سانت|سانتی‌?متر)?$", Pattern.CASE_INSENSITIVE).matcher(argument);
        return number.matches() ? Double.parseDouble(number.group(1).replace('/', '.')) : Double.NaN;
    }

    int leastRows() {
        try {
            return Integer.parseInt(argument);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
