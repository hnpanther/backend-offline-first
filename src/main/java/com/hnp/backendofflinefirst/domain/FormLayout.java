package com.hnp.backendofflinefirst.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.InstructionBlock;
import lombok.Data;
import lombok.Getter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The order a form is shown in: field references and read-only instruction texts.
 *
 * <p>An instruction is not a {@code dataType}. It has no key, so it cannot be an answer, a required
 * question, an export column, an alarm parameter, or part of a signature. A form with no
 * instruction stores no layout at all — the fields stay in their own order, and a schema version
 * that already matched keeps its id.
 */
public final class FormLayout {

    public static final String FIELD = "field";
    public static final String INSTRUCTION = "instruction";
    public static final int MAX_BODY = 2000;
    public static final int MAX_BLOCKS = 20;

    private FormLayout() {
    }

    /**
     * Field references plus the active instructions, ordered by display order. At the same order
     * the instruction comes first, so a note can sit immediately before the question that shares
     * its number. Returns null when there is no instruction: that is the shape every form had
     * before this existed.
     */
    public static List<Item> compose(List<FieldDefinitionSnapshot> fields, List<InstructionBlock> blocks) {
        boolean anyInstruction = blocks != null && blocks.stream().anyMatch(block -> block != null && !block.isRetired());
        if (!anyInstruction) {
            return null;
        }
        List<Piece> pieces = new ArrayList<>();
        if (fields != null) {
            for (FieldDefinitionSnapshot field : fields) {
                if (field == null || field.getKey() == null || field.getKey().isBlank()) {
                    continue;
                }
                int order = field.getOrder() != null ? field.getOrder() : Integer.MAX_VALUE;
                long tie = field.getId() != null ? field.getId() : 0L;
                pieces.add(new Piece(order, 1, tie, Item.field(field.getKey())));
            }
        }
        for (InstructionBlock block : blocks) {
            if (block == null || block.isRetired() || block.getBody() == null || block.getBody().isBlank()) {
                continue;
            }
            long tie = block.getId() != null ? block.getId() : 0L;
            pieces.add(new Piece(block.getSortOrder(), 0, tie, Item.instruction(block.getId(), block.getBody())));
        }
        pieces.sort(Comparator.comparingInt(Piece::order).thenComparingInt(Piece::kind).thenComparingLong(Piece::tie));
        List<Item> layout = pieces.stream().map(Piece::item).toList();
        return layout.isEmpty() ? null : List.copyOf(layout);
    }

    /** Null when there is nothing to freeze. An empty list and a field-only list are the same as absent. */
    public static List<Item> stored(List<Item> layout) {
        if (layout == null || layout.isEmpty() || layout.stream().noneMatch(Item::instruction)) {
            return null;
        }
        return layout;
    }

    public static boolean hasInstruction(List<Item> layout) {
        return stored(layout) != null;
    }

    public static List<String> instructionBodies(List<Item> layout) {
        List<Item> stored = stored(layout);
        if (stored == null) {
            return List.of();
        }
        List<String> bodies = new ArrayList<>();
        for (Item item : stored) {
            if (item.instruction() && item.getBody() != null && !item.getBody().isBlank()) {
                bodies.add(item.getBody());
            }
        }
        return bodies;
    }

    /**
     * Rows for the panel fill page. A missing layout is the field list alone.
     *
     * <p>The fields keep <b>their own order</b>, whatever the layout says: a note is anchored to
     * the next field the layout names that is present here, and shown immediately before it. A
     * note with no such field after it closes the list. So adding a note can never move an answer
     * — which it used to do to every parameter an asset adds of its own, because a class layout
     * does not name those and they were appended after everything (AGENTS.md #282). A field the
     * layout names but the form no longer has is skipped, and a note anchored to it moves on to
     * the next field. The tablet's {@code formLayoutSlots} applies the same rule.
     */
    public static List<FillRow> rows(List<FieldDefinition> fields, List<Item> layout) {
        List<FieldDefinition> present = fields == null ? List.of() : fields;
        List<Item> ordered = stored(layout);
        if (ordered == null) {
            return present.stream().map(FillRow::field).toList();
        }
        Set<String> presentKeys = new HashSet<>();
        for (FieldDefinition field : present) {
            if (field != null && field.getKey() != null) {
                presentKeys.add(field.getKey());
            }
        }
        java.util.Map<String, List<String>> notesBefore = new java.util.HashMap<>();
        List<String> pending = new ArrayList<>();
        for (Item item : ordered) {
            if (item.instruction()) {
                if (item.getBody() != null && !item.getBody().isBlank()) {
                    pending.add(item.getBody());
                }
                continue;
            }
            String key = item.getKey();
            if (key != null && presentKeys.contains(key) && !pending.isEmpty()) {
                notesBefore.computeIfAbsent(key, k -> new ArrayList<>()).addAll(pending);
                pending.clear();
            }
        }
        List<FillRow> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (FieldDefinition field : present) {
            if (field == null || field.getKey() == null || !seen.add(field.getKey())) {
                continue;
            }
            for (String body : notesBefore.getOrDefault(field.getKey(), List.of())) {
                rows.add(FillRow.note(body));
            }
            rows.add(FillRow.field(field));
        }
        for (String body : pending) {
            rows.add(FillRow.note(body));
        }
        return rows;
    }

    /** A field (or question) an editor may place a text before: its order and its label. */
    public record Anchor(int order, String label) {
        public static Anchor of(Integer order, String label) {
            return new Anchor(order != null ? order : Integer.MAX_VALUE, label == null ? "" : label);
        }
    }

    /** One line of the editor's «ترتیب نمایش» preview: a field, or a text and where it comes from. */
    public record PreviewRow(boolean instruction, String text, int order, boolean inherited) {
    }

    /**
     * What the fill form will show, in order, for the editor: the fields and the texts merged by
     * the same rule {@link #compose} freezes — order, a text before a field at the same order, then
     * id. {@code inherited} texts (a class's, seen on an asset's page) are marked as such.
     */
    public static List<PreviewRow> preview(List<Anchor> anchors, List<InstructionBlock> inherited,
                                           List<InstructionBlock> own) {
        record Placed(int order, int kind, long tie, PreviewRow row) {
        }
        List<Placed> placed = new ArrayList<>();
        if (anchors != null) {
            long index = 0;
            for (Anchor anchor : anchors) {
                placed.add(new Placed(anchor.order(), 1, index++,
                        new PreviewRow(false, anchor.label(), anchor.order(), false)));
            }
        }
        for (List<InstructionBlock> list : java.util.Arrays.asList(inherited, own)) {
            if (list == null) {
                continue;
            }
            for (InstructionBlock block : list) {
                if (block == null || block.isRetired() || block.getBody() == null || block.getBody().isBlank()) {
                    continue;
                }
                placed.add(new Placed(block.getSortOrder(), 0, block.getId() != null ? block.getId() : 0L,
                        new PreviewRow(true, block.getBody(), block.getSortOrder(), list == inherited)));
            }
        }
        placed.sort(Comparator.comparingInt(Placed::order).thenComparingInt(Placed::kind).thenComparingLong(Placed::tie));
        return placed.stream().map(Placed::row).toList();
    }

    /**
     * The anchor a text at {@code sortOrder} is shown before: the first field whose order is at
     * least it. Null means after every field. Used to preselect the editor's «جای متن».
     */
    public static Integer anchorOrderFor(List<Anchor> anchors, int sortOrder) {
        Integer best = null;
        if (anchors != null) {
            for (Anchor anchor : anchors) {
                if (anchor.order() >= sortOrder && (best == null || anchor.order() < best)) {
                    best = anchor.order();
                }
            }
        }
        return best;
    }

    /** A blank order means «after the last text». A non-number is refused before anything is stored. */
    public static Integer parseOrder(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Instruction order is not a number.");
        }
    }

    public static String requireBody(String raw) {
        String body = raw == null ? "" : raw.trim();
        if (body.isEmpty()) {
            throw new IllegalArgumentException("Instruction text is required.");
        }
        if (body.length() > MAX_BODY) {
            throw new IllegalArgumentException("Instruction text is too long.");
        }
        return body;
    }

    private record Piece(int order, int kind, long tie, Item item) {
    }

    @Data
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Item {
        private String type;
        private String key;
        private Long id;
        private String body;

        public static Item field(String key) {
            Item item = new Item();
            item.type = FIELD;
            item.key = key;
            return item;
        }

        public static Item instruction(Long id, String body) {
            Item item = new Item();
            item.type = INSTRUCTION;
            item.id = id;
            item.body = body;
            return item;
        }

        public boolean instruction() {
            return INSTRUCTION.equals(type);
        }
    }

    @Getter
    public static final class FillRow {
        private final boolean instruction;
        private final FieldDefinition field;
        private final String body;

        private FillRow(boolean instruction, FieldDefinition field, String body) {
            this.instruction = instruction;
            this.field = field;
            this.body = body;
        }

        public static FillRow note(String body) {
            return new FillRow(true, null, body);
        }

        public static FillRow field(FieldDefinition field) {
            return new FillRow(false, field, null);
        }
    }
}
