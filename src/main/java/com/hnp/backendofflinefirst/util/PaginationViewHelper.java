package com.hnp.backendofflinefirst.util;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The page numbers a pager draws, for templates.
 *
 * <p>The pagers used to loop over {@code #numbers.sequence(0, totalPages - 1)} and hide all but a
 * handful with {@code th:if}. Each hidden page still cost an iteration and left its indentation in
 * the response: the alarm history at 205,000 alarms has 8,201 pages, and the page grew from 94 KB to
 * 391 KB of mostly blank lines (docs/performance.md §4k). This returns exactly the numbers the
 * {@code th:if} let through — the first, the last, and {@code radius} either side of the current
 * page — so the loop is as long as what it shows.
 */
@Component("pagination")
public class PaginationViewHelper {

    /**
     * @param current    zero-based current page; it may lie past the end (the panel does not clamp
     *                   {@code ?page=}), in which case only the first and the last are returned
     * @param totalPages number of pages; zero or less gives no numbers
     * @param radius     how many pages to show on each side of the current one
     * @return ascending, distinct zero-based page numbers
     */
    public List<Integer> window(int current, int totalPages, int radius) {
        if (totalPages <= 0) {
            return List.of();
        }
        int last = totalPages - 1;
        int from = Math.max(1, current - radius);
        int to = Math.min(last - 1, current + radius);
        List<Integer> pages = new ArrayList<>();
        pages.add(0);
        for (int p = from; p <= to; p++) {
            pages.add(p);
        }
        if (last > 0) {
            pages.add(last);
        }
        return pages;
    }
}
