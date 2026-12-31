package com.hnp.backendofflinefirst.web.support;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every history of the panel reads from the newest line down. The services keep giving them oldest
 * first — other readers rely on that — so the list is turned here, where the page is prepared. Lines
 * of the same moment turn as well: an escalation written after its breach stays above it.
 */
public final class NewestFirst {

    private NewestFirst() {}

    public static <T> List<T> of(List<T> oldestFirst) {
        return List.copyOf(oldestFirst.reversed());
    }

    /** The same for lists kept per row, in the map's own order. */
    public static <K, T> Map<K, List<T>> ofEach(Map<K, List<T>> oldestFirst) {
        Map<K, List<T>> turned = new LinkedHashMap<>();
        oldestFirst.forEach((key, list) -> turned.put(key, of(list)));
        return turned;
    }
}
