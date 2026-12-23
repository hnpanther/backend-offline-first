package com.hnp.backendofflinefirst.printing.word;

import com.hnp.backendofflinefirst.printing.document.PrintDocument;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Answer;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.AssetSheet;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.GroupRow;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Picture;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Tone;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.hnp.backendofflinefirst.printing.word.WordPackage.W;

/**
 * Fills a Word template with one {@link PrintDocument}. It places what the document already says and
 * decides nothing: a marker the record has no answer for is left empty, never guessed and never shown
 * as a marker.
 */
@Component
@RequiredArgsConstructor
public class WordFiller {

    private static final String W14 = "http://schemas.microsoft.com/office/word/2010/wordml";
    /** A number with a sign, a date or a time; not the digits inside a code such as P-0101. */
    private static final Pattern ORDERED_NUMBER = Pattern.compile("(?<![\\p{L}\\p{N}_./:-])(?:[-+−]\\d[\\d.,]*"
            + "|\\d+(?:[/:]\\d+)+(?: \\d{1,2}:\\d{2}(?::\\d{2})?)?)(?![\\p{L}\\p{N}_-])");
    private static final double EMU_PER_CM = 360_000;
    private static final double TALLEST_CM = 22;

    private final WordImages images;

    /**
     * @param extra    facts that are not the record's: the organisation, the moment of printing
     * @param logo     the organisation's logo, or null
     * @param load     the bytes of a picture of this record, or null when they are gone
     * @param maxPhotos photographs placed; the rest are counted in a note
     */
    public record Job(PrintDocument document, Map<String, String> extra, byte[] logo,
                      Function<Picture, byte[]> load, int maxPhotos) {
    }

    public byte[] fill(byte[] template, Job job) {
        return new Filling(WordPackage.open(template), job).run();
    }

    /** Two spellings of one Persian word compare equal: ي/ی, ك/ک, joiners, digits, spaces, case. */
    static String loose(String text) {
        return text == null ? "" : Marker.clean(text).replace("\u200C", "").replaceAll("\\s+", "")
                .replace('ي', 'ی').replace('ك', 'ک').toLowerCase(Locale.ROOT);
    }

    /** What a marker becomes. Text comes after pictures: a signature's warning stands under its drawing. */
    private record Value(String text, List<Picture> pictures, double defaultWidth, boolean tick) {
        static Value of(String text) {
            return new Value(text == null ? "" : text, List.of(), 0, false);
        }
    }

    /** What a repeated row adds to the record: one group row, asset, question or reading. */
    private record Row(int number, GroupRow group, String groupKey, AssetSheet asset, Answer answer) {
        static final Row NONE = new Row(0, null, null, null, null);

        static Row blank(int number, String groupKey) {
            return new Row(number, null, groupKey, null, null);
        }
    }

    private final class Filling {
        private final WordPackage file;
        private final Job job;
        private final PrintDocument document;
        private final Map<String, WordImages.Prepared> prepared = new HashMap<>();
        private final Map<String, String> placed = new HashMap<>();
        private int pictureNumber;
        private int photos;

        Filling(WordPackage file, Job job) {
            this.file = file;
            this.job = job;
            this.document = job.document();
        }

        byte[] run() {
            for (String part : file.textParts()) {
                Document xml = file.xml(part);
                Set<Element> done = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                for (Element row : WordPackage.words(xml, "tr")) {
                    // A row inside a row already repeated is gone from the tree with its original.
                    if (attached(row, xml) && WordPackage.words(row, "tr").isEmpty()) {
                        repeat(part, row, done);
                    }
                }
                for (Element paragraph : WordPackage.words(xml, "p")) {
                    if (!done.contains(paragraph)) {
                        fill(part, paragraph, Row.NONE);
                    }
                }
            }
            stamp();
            return file.write();
        }

        // -------------------------------------------------------------- rows

        private void repeat(String part, Element row, Set<Element> done) {
            WordRows rows = WordRows.of(WordRows.markersOf(row, document.round()), this::isGroup);
            if (rows.kind() == WordRows.Kind.NONE) {
                return;
            }
            List<Row> records = records(rows);
            // An empty table keeps one line, so a page never shows a heading over nothing.
            int least = Math.max(1, rows.least());
            while (records.size() < least) {
                records.add(Row.blank(rows.least() > 0 ? records.size() + 1 : 0, rows.group()));
            }
            for (Row record : records) {
                Element copy = (Element) row.cloneNode(true);
                withoutIdentities(copy);
                row.getParentNode().insertBefore(copy, row);
                for (Element paragraph : WordPackage.words(copy, "p")) {
                    fill(part, paragraph, record);
                    done.add(paragraph);
                }
            }
            row.getParentNode().removeChild(row);
        }

        private List<Row> records(WordRows rows) {
            List<Row> records = new ArrayList<>();
            switch (rows.kind()) {
                case GROUP -> {
                    Answer group = PrintDocument.find(document.answers(), rows.group());
                    if (group != null && group.group() != null) {
                        group.group().rows().forEach(row ->
                                records.add(new Row(records.size() + 1, row, rows.group(), null, null)));
                    }
                }
                case ASSETS -> assets(rows).forEach(asset -> records.add(new Row(records.size() + 1, null, null, asset, null)));
                case QUESTIONS -> document.answers().forEach(answer ->
                        records.add(new Row(records.size() + 1, null, null, null, answer)));
                case READINGS -> assets(rows).forEach(asset -> asset.answers().stream().filter(answer -> !answer.blank())
                        .forEach(answer -> records.add(new Row(records.size() + 1, null, null, asset, answer))));
                case NONE -> { }
            }
            return records;
        }

        private List<AssetSheet> assets(WordRows rows) {
            return rows.className() == null ? document.assets() : document.assets().stream()
                    .filter(asset -> loose(asset.className()).equals(loose(rows.className()))).toList();
        }

        private boolean isGroup(Marker marker) {
            Answer answer = PrintDocument.find(document.answers(), marker.name());
            return answer == null || answer.grouped();
        }

        // -------------------------------------------------------------- one paragraph

        private void fill(String part, Element paragraph, Row row) {
            List<WordText.Found> markers = WordText.markersIn(paragraph, document.round());
            // From the end, so the places of the earlier ones do not move.
            for (int i = markers.size() - 1; i >= 0; i--) {
                WordText.Found found = markers.get(i);
                write(part, WordText.cut(paragraph, found), found.marker(), valueOf(found.marker(), row));
            }
        }

        private void write(String part, WordText.Place place, Marker marker, Value value) {
            double width = marker.centimetres(value.defaultWidth());
            for (Picture picture : value.pictures()) {
                drawing(part, place, picture, Double.isNaN(width) ? value.defaultWidth() : width);
            }
            String text = value.text();
            if (text.isEmpty()) {
                return;
            }
            Element run = place.run();
            if (value.tick()) {
                symbolFont(run);
            }
            Document xml = run.getOwnerDocument();
            String[] lines = isolate(printable(text)).split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (i > 0 || (i == 0 && !value.pictures().isEmpty())) {
                    run.appendChild(xml.createElementNS(W, "w:br"));
                }
                run.appendChild(WordText.textElement(xml, lines[i]));
            }
        }

        private Value valueOf(Marker marker, Row row) {
            return switch (marker.scope()) {
                case FACT -> fact(marker);
                case LEAST_ROWS, CLASS_FILTER -> Value.of("");
                case ROW_NUMBER -> Value.of(row.number() == 0 ? "" : String.valueOf(row.number()));
                case ASSET -> Value.of(row.asset() == null ? "" : assetFact(row.asset(), marker.column()));
                case QUESTION, READING -> generic(marker, row);
                case DOTTED -> dotted(marker, row);
                case ANSWER -> {
                    // «{{Lines.value}}» in a row of that table is the row's own value, not the whole table's.
                    if (row.groupKey() != null && marker.name().equalsIgnoreCase(row.groupKey())
                            && ("value".equals(marker.property()) || "unit".equals(marker.property()))) {
                        yield dotted(new Marker(Marker.Scope.DOTTED, marker.name(), marker.property(), null, marker.argument()), row);
                    }
                    Answer own = row.asset() == null ? null : PrintDocument.find(row.asset().answers(), marker.name());
                    Answer answer = own != null ? own : PrintDocument.find(document.answers(), marker.name());
                    yield answer == null ? unanswered(marker) : property(answer, marker);
                }
            };
        }

        private Value fact(Marker marker) {
            if (marker.name().equals("org.logo")) {
                return job.logo() == null ? Value.of("")
                        : new Value("", List.of(new Picture("logo", "LOGO", null)), 3, false);
            }
            for (Map.Entry<String, PrintDocument.Fact> fact : document.facts().entrySet()) {
                if (fact.getKey().equalsIgnoreCase(marker.name())) {
                    return Value.of(fact.getValue().value());
                }
            }
            for (Map.Entry<String, String> fact : job.extra().entrySet()) {
                if (fact.getKey().equalsIgnoreCase(marker.name())) {
                    return Value.of(fact.getValue());
                }
            }
            return Value.of("");
        }

        private String assetFact(AssetSheet asset, String column) {
            return switch (column) {
                case "name" -> asset.name();
                case "code" -> asset.code();
                case "position" -> asset.position();
                case "class" -> asset.className();
                case "status" -> asset.statusLabel();
                case "operator" -> asset.operator();
                default -> "";
            };
        }

        private Value generic(Marker marker, Row row) {
            if (row.answer() == null) {
                return Value.of("");
            }
            return switch (marker.column()) {
                case "asset" -> Value.of(row.asset().name());
                case "code" -> Value.of(row.asset().code());
                case "class" -> Value.of(row.asset().className());
                case "value" -> property(row.answer(), new Marker(Marker.Scope.ANSWER, row.answer().key(), null, null, marker.argument()));
                default -> property(row.answer(), new Marker(Marker.Scope.ANSWER, row.answer().key(), null, marker.column(), null));
            };
        }

        private Value dotted(Marker marker, Row row) {
            GroupRow line = row.group();
            if (line == null || !marker.name().equalsIgnoreCase(row.groupKey())) {
                return Value.of("");
            }
            Answer cell = line.cell(marker.column());
            if (cell != null) {
                return property(cell, marker);
            }
            return Value.of(switch (marker.column().toLowerCase(Locale.ROOT)) {
                case "parameter" -> line.parameter();
                case "value" -> line.value();
                case "unit" -> line.unit();
                case "band" -> line.band();
                case "severity" -> line.tone().label();
                default -> "";
            });
        }

        /** An unanswered choice still prints its empty box: that is what a paper form shows. */
        private Value unanswered(Marker marker) {
            return "is".equals(marker.property()) ? new Value("☐", List.of(), 0, true) : Value.of("");
        }

        private Value property(Answer answer, Marker marker) {
            String property = marker.property() == null ? "value" : marker.property();
            return switch (property) {
                case "label" -> Value.of(answer.label());
                case "unit" -> Value.of(answer.unit());
                case "status" -> Value.of(answer.blank() || answer.tone() == Tone.NONE ? "" : answer.tone().label());
                case "is" -> new Value(answer.chosen().stream().anyMatch(one -> loose(one).equals(loose(marker.argument())))
                        ? "☑" : "☐", List.of(), 0, true);
                case "signer" -> Value.of(answer.signature() == null ? "" : answer.signature().signer());
                case "signedat" -> Value.of(answer.signature() == null ? "" : answer.signature().signedAt());
                case "check" -> Value.of(answer.signature() == null ? ""
                        : "VALID".equals(answer.signature().state()) ? "معتبر" : answer.signature().warning());
                default -> value(answer);
            };
        }

        private Value value(Answer answer) {
            if (answer.signature() != null) {
                // A drawing whose answers changed afterwards must not stand there looking valid.
                String warning = answer.signature().warning();
                return new Value(warning.isEmpty() ? "" : "⚠ " + warning, answer.signature().drawings(), 4, false);
            }
            if (answer.media()) {
                List<Picture> pictures = answer.images();
                String others = pictures.size() == answer.files().size() ? "" : answer.mediaText();
                return new Value(others, pictures, 6, false);
            }
            if (answer.grouped()) {
                List<String> lines = new ArrayList<>();
                for (GroupRow line : answer.group() == null ? List.<GroupRow>of() : answer.group().rows()) {
                    List<String> cells = new ArrayList<>();
                    if (!line.parameter().isEmpty()) {
                        cells.add(line.parameter() + ": " + (line.value() + " " + line.unit()).trim());
                    }
                    line.cells().values().stream().filter(cell -> !cell.blank()).forEach(cell ->
                            cells.add(cell.label() + ": " + (cell.media() ? cell.mediaText() : (cell.text() + " " + cell.unit()).trim())));
                    lines.add(String.join("، ", cells));
                }
                return Value.of(String.join("\n", lines));
            }
            return Value.of(answer.text());
        }

        // -------------------------------------------------------------- pictures

        private void drawing(String part, WordText.Place place, Picture picture, double widthCm) {
            boolean logo = "LOGO".equals(picture.kind());
            WordImages.Prepared image = prepared.computeIfAbsent(picture.attachmentId(), id -> {
                byte[] content = logo ? job.logo() : picture.image() ? job.load().apply(picture) : null;
                return content == null ? null : images.prepare(content);
            });
            if (image == null) {
                if (!logo) {
                    note(place, "[تصویر در این فایل قرار نگرفت؛ در صفحهٔ همین سند در سامانه دیده می‌شود]");
                }
                return;
            }
            if (!logo && ++photos > job.maxPhotos()) {
                note(place, "[تصویر " + photos + " در این فایل قرار نگرفت؛ در سامانه دیده می‌شود]");
                return;
            }
            // One part of the file names a picture once, however many rows show it.
            String relationship = placed.computeIfAbsent(part + "|" + picture.attachmentId(), key ->
                    file.addPicture(part, ++pictureNumber, image.content(), image.extension()));
            double height = widthCm * image.height() / image.width();
            double width = widthCm;
            if (height > TALLEST_CM) {
                width = widthCm * TALLEST_CM / height;
                height = TALLEST_CM;
            }
            Element run = place.run();
            run.appendChild(inline(run.getOwnerDocument(), relationship, ++pictureNumber,
                    Math.round(width * EMU_PER_CM), Math.round(height * EMU_PER_CM)));
        }

        private void note(WordText.Place place, String text) {
            Element run = place.run();
            run.appendChild(WordText.textElement(run.getOwnerDocument(), text));
        }

        // -------------------------------------------------------------- the stamp of a record that is not final

        private void stamp() {
            if (document.notice() == null) {
                return;
            }
            Element body = WordPackage.words(file.xml(WordPackage.MAIN), "body").getFirst();
            Document fragment = WordPackage.parse(("""
                    <w:p xmlns:w="%s"><w:pPr><w:pBdr>\
                    <w:top w:val="single" w:sz="12" w:space="4" w:color="B42318"/><w:left w:val="single" w:sz="12" w:space="4" w:color="B42318"/>\
                    <w:bottom w:val="single" w:sz="12" w:space="4" w:color="B42318"/><w:right w:val="single" w:sz="12" w:space="4" w:color="B42318"/>\
                    </w:pBdr><w:bidi/><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:b/><w:bCs/><w:color w:val="B42318"/>\
                    <w:sz w:val="28"/><w:szCs w:val="28"/><w:rtl/></w:rPr><w:t></w:t></w:r></w:p>""")
                    .formatted(W).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            WordPackage.words(fragment, "t").getFirst().setTextContent(document.notice() + " — این نسخه سند نهایی نیست");
            Node paragraph = body.getOwnerDocument().importNode(fragment.getDocumentElement(), true);
            body.insertBefore(paragraph, body.getFirstChild());
        }
    }

    // ------------------------------------------------------------------ XML pieces

    /** Paragraph ids and bookmarks name one place in a file; a repeated row must not repeat them. */
    private static void withoutIdentities(Element row) {
        for (Element paragraph : WordPackage.words(row, "p")) {
            paragraph.removeAttributeNS(W14, "paraId");
            paragraph.removeAttributeNS(W14, "textId");
        }
        row.removeAttributeNS(W14, "paraId");
        row.removeAttributeNS(W14, "textId");
        for (String mark : List.of("bookmarkStart", "bookmarkEnd")) {
            for (Element bookmark : WordPackage.words(row, mark)) {
                bookmark.getParentNode().removeChild(bookmark);
            }
        }
    }

    private static boolean attached(Element element, Document document) {
        for (Node up = element; up != null; up = up.getParentNode()) {
            if (up == document) {
                return true;
            }
        }
        return false;
    }

    /** Replaces the run's font by one that has ☑ and ☐ on every Windows machine; size and colour stay. */
    private static void symbolFont(Element run) {
        Document xml = run.getOwnerDocument();
        Element properties = null;
        for (Node child = run.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (WordPackage.isWord(child, "rPr")) {
                properties = (Element) child;
            }
        }
        if (properties == null) {
            properties = xml.createElementNS(W, "w:rPr");
            run.insertBefore(properties, run.getFirstChild());
        }
        for (Element old : WordPackage.words(properties, "rFonts")) {
            properties.removeChild(old);
        }
        Element fonts = xml.createElementNS(W, "w:rFonts");
        for (String attribute : List.of("ascii", "hAnsi", "eastAsia", "cs")) {
            fonts.setAttributeNS(W, "w:" + attribute, "Segoe UI Symbol");
        }
        // The schema wants the style first and the fonts right after it.
        Node first = properties.getFirstChild();
        properties.insertBefore(fonts, WordPackage.isWord(first, "rStyle") ? first.getNextSibling() : first);
    }

    private static Node inline(Document into, String relationship, int id, long width, long height) {
        String xml = """
                <w:drawing xmlns:w="%s" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing">\
                <wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="%d" cy="%d"/>\
                <wp:docPr id="%d" name="Picture %d"/><a:graphic xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">\
                <a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">\
                <pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:nvPicPr>\
                <pic:cNvPr id="%d" name="Picture %d"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill>\
                <a:blip xmlns:r="%s" r:embed="%s"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>\
                <pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="%d" cy="%d"/></a:xfrm>\
                <a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic>\
                </wp:inline></w:drawing>""".formatted(W, width, height, 700_000 + id, id, 700_000 + id, id,
                WordPackage.R, relationship, width, height);
        Document parsed = WordPackage.parse(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return into.importNode(parsed.getDocumentElement(), true);
    }

    /** Characters XML cannot hold would make the whole file unreadable. */
    private static String printable(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.replace("\r\n", "\n").replace('\r', '\n').codePoints()
                .filter(c -> c == '\n' || c == '\t' || (c >= 0x20 && c != 0xFFFE && c != 0xFFFF && !(c >= 0xD800 && c <= 0xDFFF)))
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    /**
     * A Latin value in a right-to-left paragraph keeps its own order: without the marks «P-101A (Barge)»
     * is drawn with its brackets and dash on the wrong side. Within Persian text a date, a time or a
     * signed number needs the same: Word draws 1405/09/26 as 26/09/1405 and -5 as 5-.
     */
    private static String isolate(String text) {
        boolean latin = text.chars().anyMatch(c -> (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'));
        boolean persian = text.chars().anyMatch(c -> c >= 0x0600 && c <= 0x06FF);
        return latin && !persian && !text.contains("\n") ? "\u200E" + text + "\u200E"
                : ORDERED_NUMBER.matcher(text).replaceAll("\u200E$0\u200E");
    }
}
