package com.hnp.backendofflinefirst.ui;

import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * The «خروجی اکسل» of an administrative list (roadmap §67, built 2026-12-13): the audit log,
 * NFC fault reports, status requests, alarm rules, webhook receivers, devices, tablets, sessions,
 * login locks, integration keys, reference lists and documents, categories, forms and import jobs.
 *
 * <p>Each list's controller reads its file through <b>the same private query method its page
 * uses</b>, with the page's filters and order, asking for one page of {@link #limit()} rows
 * instead of the screen's 25 — so the file cannot hold a row the screen would not, and cannot
 * leave out one it would. This class only owns the parts every list shares:
 *
 * <ul>
 *   <li>the row ceiling — {@code excel.export.max-rows}, with the first-row note when cut
 *       ({@link #limit()} asks for one row more than the ceiling, which is how the writer knows);</li>
 *   <li>the cell rules — a {@link Number} is a numeric cell (an id can be sorted and filtered as a
 *       number), a timestamp is written as the page writes it, in plant time;</li>
 *   <li>the size of a text cell — Excel refuses more than 32,767 characters in one cell, and the
 *       audit log's {@code changes} can be longer; a cut cell ends with a marker.</li>
 * </ul>
 *
 * <p>A secret is never a column, masked or not: the callers never pass one (key hashes, webhook
 * secrets, device public keys, enrolment code hashes), and their tests read every cell to prove it.
 */
@Component
@RequiredArgsConstructor
public class ListExportSupport {

    /** Excel's hard limit for one cell. */
    public static final int MAX_CELL_CHARS = 32_767;
    static final String CUT_MARKER = " …[بریده شد]";

    private final AppSettingsService appSettingsService;
    private final DateUtils dateUtils;

    /** Rows to read: the ceiling plus one, so the writer can tell the list was longer. */
    public int limit() {
        return Math.max(1, appSettingsService.getExcelExportMaxRows()) + 1;
    }

    /** One page of {@link #limit()} rows, unsorted: for a query that states its own ORDER BY. */
    public Pageable unsorted() {
        return PageRequest.of(0, limit());
    }

    /** One page of {@link #limit()} rows in the page's own order. */
    public Pageable sorted(Sort sort) {
        return PageRequest.of(0, limit(), sort);
    }

    /** The order {@code WebListSupport.pageable} gives a list: newest id first. */
    public Pageable newestFirst() {
        return sorted(Sort.by(Sort.Direction.DESC, "id"));
    }

    /** Rows of a list read whole (a list that is not paged on its page), stopped at the ceiling. */
    public <T> List<T> capped(Collection<T> all) {
        int limit = limit();
        List<T> out = new ArrayList<>(Math.min(all.size(), limit));
        for (T row : all) {
            if (out.size() >= limit) {
                break;
            }
            out.add(row);
        }
        return out;
    }

    /** A timestamp as the page writes it, or an empty cell. */
    public String date(Long epochMillis) {
        return epochMillis == null ? "" : dateUtils.format(epochMillis);
    }

    /** Text no longer than one Excel cell accepts; a cut value ends with a marker. */
    public static String cell(String value) {
        if (value == null) {
            return "";
        }
        if (value.length() <= MAX_CELL_CHARS) {
            return value;
        }
        return value.substring(0, MAX_CELL_CHARS - CUT_MARKER.length()) + CUT_MARKER;
    }

    /** «بله» / «خیر», as the lists' switches read. */
    public static String yesNo(boolean value) {
        return value ? "بله" : "خیر";
    }

    /** Writes one sheet. {@code headers} are the page's column titles; a new column goes last. */
    public void write(HttpServletResponse response, String filename, String sheetName,
                      String[] headers, List<Object[]> rows) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        ExcelUtils.writeReport(response, filename,
                List.of(new ExcelUtils.ReportSheet(sheetName, headers, safe(rows))),
                max, FaMessages.exportTruncated(max));
    }

    /** Several sheets in one file, each with its own ceiling (a page with two tables). */
    public void writeSheets(HttpServletResponse response, String filename,
                            List<ExcelUtils.ReportSheet> sheets) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        List<ExcelUtils.ReportSheet> safe = new ArrayList<>(sheets.size());
        for (ExcelUtils.ReportSheet sheet : sheets) {
            safe.add(new ExcelUtils.ReportSheet(sheet.name(), sheet.headers(), safe(sheet.rows())));
        }
        ExcelUtils.writeReport(response, filename, safe, max, FaMessages.exportTruncated(max));
    }

    private static List<Object[]> safe(List<Object[]> rows) {
        return eachCell(rows, value -> value instanceof CharSequence text ? cell(text.toString()) : value);
    }

    /**
     * The same rows with every cell changed, one row at a time as the writer reaches it: a second list
     * of a 200,000-row file was as large as the first (issue R-52).
     */
    public static List<Object[]> eachCell(List<Object[]> rows, UnaryOperator<Object> change) {
        return new AbstractList<>() {
            @Override
            public Object[] get(int index) {
                Object[] row = rows.get(index);
                Object[] cells = new Object[row.length];
                for (int i = 0; i < row.length; i++) {
                    cells[i] = change.apply(row[i]);
                }
                return cells;
            }

            @Override
            public int size() {
                return rows.size();
            }
        };
    }

    /** Well under PostgreSQL's 65,535 bind parameters per statement. */
    private static final int LOOKUP_CHUNK = 1_000;

    /**
     * Rows by id for the names a file prints, read in chunks so a file of 200,000 rows never
     * binds more parameters than PostgreSQL accepts in one statement. Nulls are skipped.
     */
    public static <T> java.util.Map<Long, T> byId(Collection<Long> ids,
                                                 Function<List<Long>, ? extends Iterable<T>> load,
                                                 Function<T, Long> idOf) {
        java.util.Set<Long> distinct = new java.util.LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) {
                distinct.add(id);
            }
        }
        List<Long> all = new ArrayList<>(distinct);
        java.util.Map<Long, T> found = new java.util.HashMap<>();
        for (int from = 0; from < all.size(); from += LOOKUP_CHUNK) {
            for (T row : load.apply(all.subList(from, Math.min(all.size(), from + LOOKUP_CHUNK)))) {
                found.put(idOf.apply(row), row);
            }
        }
        return found;
    }

    /** Maps a page's rows; a convenience so a controller's export reads as one expression. */
    public static <T> List<Object[]> rows(Page<T> page, Function<T, Object[]> row) {
        return rows(page.getContent(), row);
    }

    public static <T> List<Object[]> rows(Collection<T> items, Function<T, Object[]> row) {
        List<Object[]> out = new ArrayList<>(items.size());
        for (T item : items) {
            out.add(row.apply(item));
        }
        return out;
    }
}
