package com.hnp.backendofflinefirst.ui;

import com.hnp.backendofflinefirst.entity.AssetClass;

import java.text.Collator;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The classes of a select, in the order a person looks for them: by name, a sub-class under its
 * parent as «پمپ › پمپ سانتریفیوژ», so the parent's name finds its sub-classes in the search box too.
 */
public final class AssetClassOptions {

    public record Option(Long id, String label) {}

    private AssetClassOptions() {}

    public static List<Option> of(Collection<AssetClass> classes) {
        Map<Long, AssetClass> byId = classes.stream().collect(Collectors.toMap(AssetClass::getId, Function.identity()));
        Collator order = Collator.getInstance(Locale.forLanguageTag("fa"));
        return classes.stream()
                .map(c -> new Option(c.getId(), path(c, byId, new HashSet<>())))
                .sorted(Comparator.comparing(Option::label, order).thenComparing(Option::id))
                .toList();
    }

    private static String path(AssetClass c, Map<Long, AssetClass> byId, Set<Long> seen) {
        seen.add(c.getId());
        AssetClass parent = c.getParentId() == null ? null : byId.get(c.getParentId());
        return parent == null || seen.contains(parent.getId()) ? c.getName() : path(parent, byId, seen) + " › " + c.getName();
    }
}
