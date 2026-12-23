package com.hnp.backendofflinefirst.printing.word;

import org.w3c.dom.Element;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** What a table row repeats for, read from the markers in it. */
record WordRows(Kind kind, String group, int least, String className) {

    enum Kind { NONE, GROUP, ASSETS, QUESTIONS, READINGS }

    static final int MOST_LEAST_ROWS = 200;

    static List<WordText.Found> markersOf(Element row, boolean round) {
        return WordPackage.words(row, "p").stream()
                .flatMap(paragraph -> WordText.markersIn(paragraph, round).stream()).toList();
    }

    /** The one kind this row repeats for. Two kinds in one row is a mistake the upload refuses. */
    static WordRows of(List<WordText.Found> markers, java.util.function.Predicate<Marker> isGroup) {
        Set<String> kinds = kinds(markers, isGroup);
        int least = 0;
        String className = null;
        for (WordText.Found found : markers) {
            if (found.marker().scope() == Marker.Scope.LEAST_ROWS) {
                least = Math.clamp(found.marker().leastRows(), 0, MOST_LEAST_ROWS);
            } else if (found.marker().scope() == Marker.Scope.CLASS_FILTER) {
                className = found.marker().argument();
            }
        }
        if (kinds.isEmpty()) {
            return new WordRows(className == null ? Kind.NONE : Kind.ASSETS, null, least, className);
        }
        String kind = kinds.iterator().next();
        return switch (kind) {
            case "assets" -> new WordRows(Kind.ASSETS, null, least, className);
            case "questions" -> new WordRows(Kind.QUESTIONS, null, least, null);
            case "readings" -> new WordRows(Kind.READINGS, null, least, className);
            default -> new WordRows(Kind.GROUP, kind.substring("group:".length()), least, null);
        };
    }

    static Set<String> kinds(List<WordText.Found> markers, java.util.function.Predicate<Marker> isGroup) {
        Set<String> kinds = new TreeSet<>();
        for (WordText.Found found : markers) {
            Marker marker = found.marker();
            switch (marker.scope()) {
                case ASSET -> kinds.add("assets");
                case QUESTION -> kinds.add("questions");
                case READING -> kinds.add("readings");
                case DOTTED -> {
                    if (isGroup.test(marker)) {
                        kinds.add("group:" + marker.name().toLowerCase(Locale.ROOT));
                    }
                }
                default -> { }
            }
        }
        return kinds;
    }
}
