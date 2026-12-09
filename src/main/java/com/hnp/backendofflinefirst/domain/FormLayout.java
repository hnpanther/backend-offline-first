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
     * Rows for the panel fill page. A missing layout is the field list alone. A layout that names
     * a field the snapshot no longer has is skipped, and a field the layout forgot is appended,
     * so an instruction can never hide an answer.
     */
    public static List<FillRow> rows(List<FieldDefinition> fields, List<Item> layout) {
        List<FieldDefinition> present = fields == null ? List.of() : fields;
        List<Item> ordered = stored(layout);
        if (ordered == null) {
            return present.stream().map(FillRow::field).toList();
        }
        java.util.Map<String, FieldDefinition> byKey = new java.util.LinkedHashMap<>();
        for (FieldDefinition field : present) {
            if (field != null && field.getKey() != null) {
                byKey.putIfAbsent(field.getKey(), field);
            }
        }
        List<FillRow> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Item item : ordered) {
            if (item.instruction()) {
                if (item.getBody() != null && !item.getBody().isBlank()) {
                    rows.add(FillRow.note(item.getBody()));
                }
                continue;
            }
            FieldDefinition field = item.getKey() == null ? null : byKey.get(item.getKey());
            if (field != null && seen.add(field.getKey())) {
                rows.add(FillRow.field(field));
            }
        }
        for (FieldDefinition field : present) {
            if (field != null && field.getKey() != null && seen.add(field.getKey())) {
                rows.add(FillRow.field(field));
            }
        }
        return rows;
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
