package com.hnp.backendofflinefirst.printing.document;

import com.hnp.backendofflinefirst.printing.document.PrintDocument.Answer;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.AssetSheet;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Kind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How a round's assets are laid out on the standard page: assets asked the same few questions share one
 * table, a row each; an asset with many questions, a signature or a table of its own gets a block. The
 * choice follows the frozen questions, so assets whose questions differ never share a heading that would
 * be wrong for one of them.
 */
public final class AssetTables {

    private static final int COLUMNS_PORTRAIT = 6;
    private static final int COLUMNS_LANDSCAPE = 11;

    private AssetTables() {
    }

    /** @param columns empty when the assets are printed as blocks */
    public record Section(String className, List<String> notes, List<Column> columns, List<AssetSheet> assets) {
        public boolean table() {
            return !columns.isEmpty();
        }
    }

    public record Column(String key, String label, String unit) {
    }

    public static List<Section> sections(PrintDocument document, boolean landscape) {
        int most = landscape ? COLUMNS_LANDSCAPE : COLUMNS_PORTRAIT;
        Map<List<Object>, List<AssetSheet>> alike = new LinkedHashMap<>();
        for (AssetSheet asset : document.assets()) {
            List<Object> shape = new ArrayList<>();
            shape.add(asset.className());
            for (Answer answer : asset.answers()) {
                shape.add(new Column(answer.key(), answer.label(), answer.unit()));
                shape.add(answer.signed() || answer.grouped() ? answer.kind() : Kind.TEXT);
            }
            alike.computeIfAbsent(shape, key -> new ArrayList<>()).add(asset);
        }
        List<Section> sections = new ArrayList<>();
        for (List<AssetSheet> assets : alike.values()) {
            List<Answer> answers = assets.getFirst().answers();
            boolean fits = !answers.isEmpty() && answers.size() <= most
                    && answers.stream().noneMatch(answer -> answer.signed() || answer.grouped());
            Set<String> notes = new LinkedHashSet<>();
            if (fits) {
                assets.forEach(asset -> asset.items().stream().filter(item -> item.note() != null)
                        .forEach(item -> notes.add(item.note())));
            }
            sections.add(new Section(assets.getFirst().className(), List.copyOf(notes),
                    fits ? answers.stream().map(a -> new Column(a.key(), a.label(), a.unit())).toList() : List.of(),
                    List.copyOf(assets)));
        }
        return sections;
    }

    /** A photograph for the pages after the answers, with what it is a photograph of. */
    public record Photo(String attachmentId, String caption) {
    }

    /** Every photograph of the record once, in reading order. Signatures are not photographs. */
    public static List<Photo> photos(PrintDocument document) {
        Map<String, Photo> photos = new LinkedHashMap<>();
        document.answers().forEach(answer -> collect(photos, answer, ""));
        document.assets().forEach(asset -> asset.answers().forEach(answer -> collect(photos, answer, captionOf(asset))));
        return List.copyOf(photos.values());
    }

    /** With its code: a plant has several assets of one name, and a photograph must say which it shows. */
    private static String captionOf(AssetSheet asset) {
        return asset.name() + " · " + (asset.code().isEmpty() ? "" : asset.code() + " · ");
    }

    private static void collect(Map<String, Photo> photos, Answer answer, String prefix) {
        answer.images().forEach(picture ->
                photos.putIfAbsent(picture.attachmentId(), new Photo(picture.attachmentId(), prefix + answer.label())));
        if (answer.group() != null) {
            int number = 0;
            for (PrintDocument.GroupRow row : answer.group().rows()) {
                String where = prefix + answer.label() + " · ردیف " + ++number + " · ";
                row.cells().values().forEach(cell -> collect(photos, cell, where));
            }
        }
    }

    /** Signatures of the round's own questions or the filing, in order; an asset's stand in its block. */
    public static List<Answer> signatures(PrintDocument document) {
        return document.answers().stream().filter(Answer::signed).toList();
    }
}
