package com.hnp.backendofflinefirst.util;

import com.hnp.backendofflinefirst.repository.UserRepository.UserLabel;

import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

/** What {@code user-picker.js} reads, on the page and from its search. */
public final class UserPickerHelper {

    private UserPickerHelper() {}

    public record Item(String id, String label, String username, boolean active) {}

    public static List<Item> toPickerItems(Collection<UserLabel> users) {
        return users.stream()
                .map(u -> new Item(String.valueOf(u.id()), u.label(), u.username(), u.active()))
                .toList();
    }

    public static String toCsv(List<?> ids) {
        if (ids == null || ids.isEmpty()) return "";
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}
