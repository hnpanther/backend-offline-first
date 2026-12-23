package com.hnp.backendofflinefirst.reporting.query;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * An author's statement taken apart just enough to run it safely: one {@code SELECT}, its
 * {@code :parameters} turned into bound values, its comments removed.
 *
 * <p>This is not what keeps the data safe — the read-only role, the read-only transaction and the
 * scope inside the views do that. It gives a mistake a sentence instead of a database error, and
 * closes the few functions that have no business in a report.
 *
 * @param names every parameter in the order it is bound, repeated as often as it is used
 */
public final class ReportSql {

    public static final int MAX_LENGTH = 50_000;

    /** Functions that wait, lock, signal, run text as SQL, or touch the run's own settings. */
    private static final Pattern FORBIDDEN = Pattern.compile("set_config|current_setting|pg_sleep.*|pg_(try_)?advisory.*|pg_terminate_backend"
            + "|pg_cancel_backend|pg_notify|pg_read_.*|pg_ls_.*|pg_stat_file|dblink.*|lo_.*|(query|cursor|table|schema|database)_to_xml.*"
            + "|nextval|setval|pg_reload_conf|pg_logical.*|pg_create.*|pg_drop.*|scope_ready|scope_all|scope_units");

    /** What stands before a «*» that means «every column» rather than «times» or {@code count(*)}. */
    private static final Pattern STAR = Pattern.compile("(?i)(\\bselect|\\bdistinct|\\ball|[,.)/])\\s*$");

    private final List<Piece> pieces = new ArrayList<>();
    private final Set<String> names = new LinkedHashSet<>();
    private final Set<String> words = new LinkedHashSet<>();

    private boolean everything;

    private record Piece(String text, boolean parameter, int at) {
    }

    /** @param positions for each character sent, where it stood in the author's text */
    public record Prepared(String sql, List<String> names, int[] positions) {
    }

    private ReportSql() {
    }

    /** @throws IllegalArgumentException with a Persian sentence for the author */
    public static ReportSql parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("متن گزارش خالی است.");
        }
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("متن گزارش بلندتر از اندازهٔ مجاز است.");
        }
        ReportSql sql = new ReportSql();
        sql.read(text);
        return sql;
    }

    public Set<String> parameterNames() {
        return Set.copyOf(names);
    }

    /** In order of first use. */
    public List<String> orderedParameterNames() {
        return List.copyOf(names);
    }

    /** Whether it takes a view's columns without naming them: {@code SELECT *}, {@code r.*}. */
    public boolean takesEverything() {
        return everything;
    }

    /** Every bare or quoted name in the statement, lower-cased; to ask whether it uses a view or a column. */
    public boolean mentions(String word) {
        return words.contains(word.toLowerCase(Locale.ROOT));
    }

    /** @param cast the SQL type each parameter is bound as */
    public Prepared prepare(Function<String, String> cast) {
        StringBuilder sql = new StringBuilder();
        List<String> bound = new ArrayList<>();
        List<Integer> positions = new ArrayList<>();
        for (Piece piece : pieces) {
            String text = piece.parameter() ? "CAST(? AS " + cast.apply(piece.text()) + ")" : piece.text();
            if (piece.parameter()) {
                bound.add(piece.text());
            }
            for (int i = 0; i < text.length(); i++) {
                positions.add(piece.parameter() ? piece.at() : piece.at() + i);
            }
            sql.append(text);
        }
        return new Prepared(sql.toString(), bound, positions.stream().mapToInt(Integer::intValue).toArray());
    }

    // ------------------------------------------------------------------

    private void read(String s) {
        int from = 0;
        int i = 0;
        boolean ended = false;
        String first = null;
        while (i < s.length()) {
            char c = s.charAt(i);
            char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            if (c == '\0') {
                throw new IllegalArgumentException("متن گزارش نویسهٔ نامعتبر دارد.");
            }
            if (c == '-' && next == '-' || c == '/' && next == '*') {
                keep(s, from, i);
                int end = c == '-' ? lineEnd(s, i) : commentEnd(s, i);
                pieces.add(new Piece(" ", false, i));
                from = i = end;
                continue;
            }
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == ';') {
                keep(s, from, i);
                ended = true;
                from = ++i;
                continue;
            }
            if (ended) {
                throw new IllegalArgumentException("هر گزارش فقط یک دستور دارد؛ پس از «;» چیز دیگری ننویسید.");
            }
            if (c == '\'') {
                i = stringEnd(s, i, false);
            } else if (c == '"') {
                int end = stringEnd(s, i, false);
                String name = s.substring(i + 1, end - 1).replace("\"\"", "\"");
                if (name.getBytes(StandardCharsets.UTF_8).length > 63) {
                    throw new IllegalArgumentException("عنوان «" + name + "» بلند است و پایگاه داده آن را می‌بُرد. عنوان ستون فارسی حداکثر حدود ۳۰ حرف.");
                }
                word(s, name, end);
                i = end;
            } else if (c == '$' && dollarTag(s, i) != null) {
                String tag = dollarTag(s, i);
                int end = s.indexOf(tag, i + tag.length());
                if (end < 0) {
                    throw new IllegalArgumentException("رشتهٔ «" + tag + "» بسته نشده است.");
                }
                i = end + tag.length();
            } else if (Character.isLetter(c) || c == '_') {
                int end = wordEnd(s, i);
                String word = s.substring(i, end).toLowerCase(Locale.ROOT);
                char quote = end < s.length() ? s.charAt(end) : 0;
                if (quote == '\'' && word.equals("e")) {
                    i = stringEnd(s, end, true);
                } else if (word.equals("u") && quote == '&') {
                    throw new IllegalArgumentException("نوشتن متن با U& پشتیبانی نمی‌شود.");
                } else {
                    if (first == null) {
                        first = word;
                        if (!word.equals("select") && !word.equals("with")) {
                            throw new IllegalArgumentException("گزارش باید با SELECT یا WITH شروع شود.");
                        }
                    }
                    word(s, word, end);
                    i = end;
                }
            } else if (Character.isDigit(c)) {
                i = wordEnd(s, i);
            } else if (c == ':' && next == ':') {
                i += 2;
            } else if (c == ':' && (Character.isLetter(next) || next == '_')) {
                keep(s, from, i);
                int end = wordEnd(s, i + 1);
                String name = s.substring(i + 1, end).toLowerCase(Locale.ROOT);
                if (!name.matches("[a-z_][a-z0-9_]{0,39}")) {
                    throw new IllegalArgumentException("نام فیلتر «:" + name + "» فقط حرف لاتین، رقم و زیرخط می‌پذیرد.");
                }
                names.add(name);
                pieces.add(new Piece(name, true, i));
                from = i = end;
            } else if (c == '?') {
                // An operator of jsonb; doubled, or the driver would take it for a parameter.
                keep(s, from, i + 1);
                pieces.add(new Piece("?", false, i));
                from = ++i;
            } else {
                if (first == null && c != '(') {
                    throw new IllegalArgumentException("گزارش باید با SELECT یا WITH شروع شود.");
                }
                everything |= c == '*' && STAR.matcher(s.substring(Math.max(0, i - 40), i)).find();
                i++;
            }
        }
        keep(s, from, s.length());
        if (first == null) {
            throw new IllegalArgumentException("متن گزارش خالی است.");
        }
    }

    private void word(String s, String word, int end) {
        String name = word.toLowerCase(Locale.ROOT);
        words.add(name);
        int after = end;
        while (after < s.length() && Character.isWhitespace(s.charAt(after))) {
            after++;
        }
        if (after < s.length() && s.charAt(after) == '(' && FORBIDDEN.matcher(name).matches()) {
            throw new IllegalArgumentException("تابع " + word + " در گزارش مجاز نیست.");
        }
    }

    private void keep(String s, int from, int to) {
        if (to > from) {
            pieces.add(new Piece(s.substring(from, to), false, from));
        }
    }

    private static int wordEnd(String s, int from) {
        int i = from;
        while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_' || s.charAt(i) == '$')) {
            i++;
        }
        return i;
    }

    private static int lineEnd(String s, int from) {
        int end = s.indexOf('\n', from);
        return end < 0 ? s.length() : end;
    }

    private static int commentEnd(String s, int from) {
        int depth = 0;
        for (int i = from; i + 1 < s.length(); i++) {
            if (s.charAt(i) == '/' && s.charAt(i + 1) == '*') {
                depth++;
                i++;
            } else if (s.charAt(i) == '*' && s.charAt(i + 1) == '/') {
                i++;
                if (--depth == 0) {
                    return i + 1;
                }
            }
        }
        throw new IllegalArgumentException("توضیح «/*» بسته نشده است.");
    }

    private static int stringEnd(String s, int from, boolean escapes) {
        char quote = s.charAt(from);
        for (int i = from + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escapes && c == '\\') {
                i++;
            } else if (c == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) {
                    i++;
                } else {
                    return i + 1;
                }
            }
        }
        throw new IllegalArgumentException(quote == '"' ? "عنوان داخل \" \" بسته نشده است." : "متن داخل ' ' بسته نشده است.");
    }

    private static String dollarTag(String s, int from) {
        int end = s.indexOf('$', from + 1);
        return end > 0 && s.substring(from + 1, end).matches("([A-Za-z_][A-Za-z0-9_]*)?") ? s.substring(from, end + 1) : null;
    }
}
