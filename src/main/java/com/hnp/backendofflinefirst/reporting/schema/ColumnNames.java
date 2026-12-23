package com.hnp.backendofflinefirst.reporting.schema;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Column names from question keys. The questions are named in the order they were created, each with
 * its companions, so a question added later can take only a new name: a published report never starts
 * reading something else under a name it already uses.
 */
final class ColumnNames {

    /** PostgreSQL's 63 bytes, less room for a companion's ending and a number. */
    private static final int LONGEST = 48;

    private final Set<String> taken = new HashSet<>();

    ColumnNames(Iterable<ReportColumn> fixed) {
        fixed.forEach(column -> taken.add(column.name()));
    }

    String next(String prefix, String key) {
        StringBuilder name = new StringBuilder(prefix);
        for (char c : key.toLowerCase(Locale.ROOT).toCharArray()) {
            name.append(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' ? c : '_');
        }
        return free(name.length() <= LONGEST ? name.toString()
                : name.substring(0, LONGEST - 7) + "_" + Integer.toHexString(key.hashCode() & 0xFFFFFF));
    }

    String companion(String name, String ending) {
        return free(name + ending);
    }

    private String free(String wanted) {
        String name = wanted;
        for (int number = 2; !taken.add(name); number++) {
            name = wanted + "_" + number;
        }
        return name;
    }
}
