package com.hnp.backendofflinefirst.printing.document;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One filing or one log sheet as a printed page shows it — assembled once, from what the record froze,
 * and read by both the standard page and the Word filler. Neither of them reads an answer itself, so
 * the two can never disagree, and both say what the record's own page in the panel says.
 *
 * @param facts    the header facts by marker name ({@code form.reporter}, {@code round.unit}), in order
 * @param notice   what a record that is not final must be stamped with; null for a final one
 * @param items    the filing's questions, or the round's own questions, with the read-only texts between
 * @param assets   the round's assets; empty for a filing and for a round without assets
 */
public record PrintDocument(boolean round, Long id, String title, String statusLabel, String notice,
                            Map<String, Fact> facts, List<Item> items, List<AssetSheet> assets) {

    public PrintDocument {
        facts = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(facts));
        items = List.copyOf(items);
        assets = List.copyOf(assets);
    }

    /** A header fact. {@code value} is empty, never null, when the record has none. */
    public record Fact(String label, String value) {
        public Fact {
            value = value == null || "—".equals(value) ? "" : value;
        }

        public boolean blank() {
            return value.isBlank();
        }
    }

    /** One place in the list: a read-only text, or an answer. */
    public record Item(String note, Answer answer) {
        public static Item note(String text) {
            return new Item(text, null);
        }

        public static Item answer(Answer answer) {
            return new Item(null, answer);
        }
    }

    public enum Kind { TEXT, LONG_TEXT, MEDIA, SIGNATURE, GROUP }

    /** How the reading was judged when it was recorded; printed as a sign and a word, not by colour alone. */
    public enum Tone {
        NONE("", ""), WARNING("▲", "هشدار"), DANGER("■", "خطر");

        private final String sign;
        private final String label;

        Tone(String sign, String label) {
            this.sign = sign;
            this.label = label;
        }

        public String sign() {
            return sign;
        }

        public String label() {
            return label;
        }
    }

    /**
     * @param text   the answer as the panel words it; empty when nothing was recorded
     * @param chosen the raw options of a choice answer, for a tick beside a printed option
     */
    public record Answer(String key, String label, String unit, Kind kind, String text, Tone tone,
                         Set<String> chosen, List<Picture> files, Signature signature, Group group) {
        public Answer {
            text = text == null || "—".equals(text) ? "" : text;
            unit = unit == null ? "" : unit;
            tone = tone == null ? Tone.NONE : tone;
            chosen = chosen == null ? Set.of() : Set.copyOf(chosen);
            files = files == null ? List.of() : List.copyOf(files);
        }

        public boolean blank() {
            return text.isBlank() && files.isEmpty() && signature == null && (group == null || group.rows().isEmpty());
        }

        public boolean media() {
            return kind == Kind.MEDIA;
        }

        public boolean signed() {
            return kind == Kind.SIGNATURE;
        }

        public boolean grouped() {
            return kind == Kind.GROUP;
        }

        public boolean longText() {
            return kind == Kind.LONG_TEXT;
        }

        public List<Picture> images() {
            return files.stream().filter(Picture::image).toList();
        }

        /** What stands in a table cell for files: a page cannot print a sound or a film. */
        public String mediaText() {
            List<String> parts = new ArrayList<>();
            count(parts, "IMAGE", "تصویر");
            count(parts, "AUDIO", "فایل صوتی");
            count(parts, "VIDEO", "ویدئو");
            count(parts, "MISSING", "فایل در دسترس نیست");
            return String.join("، ", parts);
        }

        private void count(List<String> parts, String kind, String word) {
            long n = files.stream().filter(p -> kind.equals(p.kind())).count();
            if (n > 0) {
                parts.add(n + " " + word);
            }
        }
    }

    /** One stored file. {@code kind} is IMAGE, AUDIO, VIDEO or MISSING; only an image is printed. */
    public record Picture(String attachmentId, String kind, String mimeType) {
        public boolean image() {
            return "IMAGE".equals(kind);
        }
    }

    /**
     * @param state   VALID, STALE, NOT_BOUND or UNVERIFIED — the panel's own verdict, judged now
     * @param warning empty when the signature still covers what is printed
     */
    public record Signature(String signer, String signedAt, String state, String warning, List<Picture> drawings) {
    }

    /** A repeating group. {@code parameters} is the asset-parameter kind, whose reading is not a column. */
    public record Group(boolean parameters, List<Column> columns, List<GroupRow> rows) {
        public record Column(String key, String label) {
        }
    }

    /** The first five are filled for the asset-parameter kind only. */
    public record GroupRow(String parameter, String value, String unit, String band, Tone tone,
                           Map<String, Answer> cells) {
        /** The row's extra columns, or for a free group every column. */
        public Answer cell(String column) {
            for (Map.Entry<String, Answer> cell : cells.entrySet()) {
                if (cell.getKey().equalsIgnoreCase(column)) {
                    return cell.getValue();
                }
            }
            return null;
        }
    }

    /**
     * @param read     false when no reading of the asset stands
     * @param rejected that there was one and a supervisor rejected it (V87)
     */
    public record AssetSheet(Long assetId, String name, String code, String position, Long classId, String className,
                             boolean read, Tone tone, String operator, List<Item> items, boolean rejected) {
        public AssetSheet(Long assetId, String name, String code, String position, Long classId, String className,
                          boolean read, Tone tone, String operator, List<Item> items) {
            this(assetId, name, code, position, classId, className, read, tone, operator, items, false);
        }

        public List<Answer> answers() {
            return items.stream().map(Item::answer).filter(java.util.Objects::nonNull).toList();
        }

        /** «عادی», «هشدار», «خطر», that nobody read it, or that its reading was rejected. */
        public String statusLabel() {
            return rejected ? "ثبت رد شد" : !read ? "ثبت نشده" : tone == Tone.NONE ? "عادی" : tone.label();
        }
    }

    public List<Answer> answers() {
        return items.stream().map(Item::answer).filter(java.util.Objects::nonNull).toList();
    }

    public String fact(String name) {
        Fact fact = facts.get(name);
        return fact == null ? "" : fact.value();
    }

    /** The answer with this key, compared without case, or null. */
    public static Answer find(List<Answer> answers, String key) {
        String wanted = key.toLowerCase(Locale.ROOT);
        for (Answer answer : answers) {
            if (answer.key().toLowerCase(Locale.ROOT).equals(wanted)) {
                return answer;
            }
        }
        return null;
    }

    public long assetsRead() {
        return assets.stream().filter(AssetSheet::read).count();
    }
}
