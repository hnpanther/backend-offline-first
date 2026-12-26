package com.hnp.backendofflinefirst.printing;

import com.hnp.backendofflinefirst.printing.document.AssetTables;
import com.hnp.backendofflinefirst.printing.document.PrintDocument;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Answer;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.AssetSheet;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Fact;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Group;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.GroupRow;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Item;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Kind;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Picture;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Signature;
import com.hnp.backendofflinefirst.printing.document.PrintDocument.Tone;
import com.hnp.backendofflinefirst.printing.word.MarkerCatalog;
import com.hnp.backendofflinefirst.printing.word.RejectedTemplateException;
import com.hnp.backendofflinefirst.printing.word.StarterTemplate;
import com.hnp.backendofflinefirst.printing.word.WordFiller;
import com.hnp.backendofflinefirst.printing.word.WordImages;
import com.hnp.backendofflinefirst.printing.word.WordTemplateInspector;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A Word template from upload to filled file, without a database. The filled files are opened with
 * Apache POI's Word reader — a second opinion on whether what was written is a Word document at all.
 */
class WordPrintTest {

    private static final String W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";

    private final WordTemplateInspector inspector = new WordTemplateInspector();
    private final WordFiller filler = new WordFiller(new WordImages());

    // ------------------------------------------------------------------ filling

    @Test
    void markerSplitAcrossRunsKeepsTheFirstRunsFormatting() throws IOException {
        String body = "<w:p><w:r><w:t>شماره: {{form</w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>.id</w:t></w:r>"
                + "<w:proofErr w:type=\"spellEnd\"/><w:r><w:t>}} و وضعیت </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>{{form.status}}.</w:t></w:r></w:p>";
        String xml = documentXml(fill(docx(body), filing()));
        assertThat(text(xml)).isEqualTo("شماره: 51 و وضعیت تأییدشده.");
        assertThat(xml).containsPattern("<w:r><w:rPr><w:b/></w:rPr><w:t xml:space=\"preserve\">تأییدشده</w:t></w:r>");
    }

    @Test
    void invisibleMarksPersianDigitsAndCaseInAMarkerDoNotMatter() throws IOException {
        String xml = documentXml(fill(docx(p("{{\u200F PRESSURE \u200E}} {{ pressure.unit }} {{form.ID}}")), filing()));
        assertThat(text(xml)).isEqualTo("12.5 \u200Ebar\u200E 51");
    }

    @Test
    void aGroupRowRepeatsForEveryLineAndKeepsItsLeastRows() throws IOException {
        XWPFDocument document = open(fill(docx(table(row("#", "قطعه"), row("{{#}}{{rows:4}}", "{{Parts.name}}"))), filing()));
        XWPFTable table = document.getTables().getFirst();
        assertThat(table.getRows()).hasSize(5);
        assertThat(cells(table, 1)).containsExactly("1", "بلبرینگ");
        assertThat(cells(table, 2)).containsExactly("2", "کاسه‌نمد");
        assertThat(cells(table, 3)).containsExactly("3", "");
        assertThat(cells(table, 4)).containsExactly("4", "");
    }

    @Test
    void anEmptyGroupLeavesOneBlankRowAndNoMarker() throws IOException {
        PrintDocument empty = filing(new Answer("Parts", "قطعات", "", Kind.GROUP, "", null, null, null, null,
                new Group(false, List.of(), List.of())));
        XWPFDocument document = open(fill(docx(table(row("{{#}}", "{{Parts.name}}"))), empty));
        assertThat(document.getTables().getFirst().getRows()).hasSize(1);
        assertThat(cells(document.getTables().getFirst(), 0)).containsExactly("", "");
    }

    @Test
    void anAssetRowReadsEachAssetsOwnAnswerAndClassFilterHolds() throws IOException {
        XWPFDocument document = open(fill(docx(table(
                row("{{asset.name}}{{assets:پمپ}}", "{{Pressure}}", "{{Pressure.status}}", "{{asset.status}}"))
                + table(row("{{reading.asset}}", "{{reading.label}}", "{{reading.value}} {{reading.unit}}"))), round()));
        XWPFTable pumps = document.getTables().getFirst();
        assertThat(pumps.getRows()).hasSize(2);
        assertThat(cells(pumps, 0)).containsExactly("پمپ ۱", "3.1", "", "عادی");
        assertThat(cells(pumps, 1)).containsExactly("پمپ ۲", "9.9", "خطر", "خطر");
        XWPFTable readings = document.getTables().get(1);
        assertThat(readings.getRows()).hasSize(3);
        assertThat(cells(readings, 2)).containsExactly("فن ۱", "دما", "40 \u200EC\u200E");
    }

    @Test
    void choicesAreTickedByOptionAndAnUnansweredOneStaysEmpty() throws IOException {
        String xml = documentXml(fill(docx(p("{{Type.is:گرم}} {{Type.is:سرد}} {{Missing.is:x}}")), filing()));
        assertThat(text(xml)).isEqualTo("☑ ☐ ☐");
    }

    @Test
    void aSignatureThatNoLongerCoversTheAnswersSaysSoBesideItsDrawing() throws IOException {
        byte[] filled = fill(docx(p("{{sign:4}} {{sign.signer}} {{sign.signedAt}}")), filing());
        String xml = documentXml(filled);
        assertThat(text(xml)).contains("⚠ امضا پیش از تغییر پاسخ‌ها گرفته شده است").contains("علی رضایی").contains("1405/10/02 08:00");
        XWPFDocument document = open(filled);
        assertThat(document.getAllPictures()).hasSize(1);
        assertThat(xml).contains("cx=\"1440000\"");
    }

    @Test
    void aPhotoTheServerCannotReadLeavesANoteAndNeverAHole() throws IOException {
        String xml = documentXml(filler.fill(docx(p("{{Photo}}")), new WordFiller.Job(filing(), Map.of(), null,
                picture -> "RIFF....WEBPVP8 ".getBytes(StandardCharsets.US_ASCII), 60)));
        assertThat(text(xml)).contains("تصویر در این فایل قرار نگرفت");
    }

    @Test
    void photosBeyondTheCeilingAreCountedNotDropped() throws IOException {
        Answer photos = answer("Photo", Kind.MEDIA, "", List.of(new Picture("a", "IMAGE", "image/png"), new Picture("b", "IMAGE", "image/png")));
        byte[] filled = filler.fill(docx(p("{{Photo}}")), new WordFiller.Job(filing(photos), Map.of(), null, picture -> png(), 1));
        assertThat(open(filled).getAllPictures()).hasSize(1);
        assertThat(text(documentXml(filled))).contains("تصویر 2 در این فایل قرار نگرفت");
    }

    @Test
    void markersInHeadersAndTextBoxesAreFilledToo() throws IOException {
        Map<String, String> parts = parts("<w:p><w:r><w:pict><v:shape xmlns:v=\"urn:schemas-microsoft-com:vml\"><v:textbox><w:txbxContent>"
                + p("{{form.unit}}") + "</w:txbxContent></v:textbox></v:shape></w:pict></w:r><w:r><w:t>{{form.id}}</w:t></w:r></w:p>");
        parts.put("word/header1.xml", "<w:hdr " + W + ">" + p("{{org.name}}") + "</w:hdr>");
        byte[] filled = fill(zip(parts), filing());
        assertThat(text(part(filled, "word/document.xml"))).isEqualTo("واحد یک51");
        assertThat(text(part(filled, "word/header1.xml"))).isEqualTo("سازمان نمونه");
    }

    @Test
    void aRecordThatIsNotFinalIsStampedInTheFile() throws IOException {
        PrintDocument draft = new PrintDocument(false, 1L, "پرمیت", "پیش‌نویس", "پیش‌نویس", Map.of("form.id", new Fact("", "1")), List.of(), List.of());
        assertThat(text(documentXml(fill(docx(p("{{form.id}}")), draft)))).startsWith("پیش‌نویس — این نسخه سند نهایی نیست");
        assertThat(text(documentXml(fill(docx(p("{{form.id}}")), filing())))).isEqualTo("51");
    }

    @Test
    void textIsNeverReadAsAMarkerXmlOrControlCharacter() throws IOException {
        Answer sly = answer("Pressure", Kind.TEXT, "{{form.reporter}} <w:p/> & \u0007 خط۱\nخط۲", List.of());
        String xml = documentXml(fill(docx(p("{{Pressure}} | {{form.id}}")), filing(sly)));
        assertThat(text(xml)).isEqualTo("{{form.reporter}} <w:p/> &  خط۱خط۲ | 51");
        assertThat(xml).contains("<w:br/>");
    }

    @Test
    void otherPartsOfTheTemplateAreWrittenBackByteForByte() throws IOException {
        Map<String, String> parts = parts(p("{{form.id}}"));
        parts.put("word/fonts/font1.odttf", "\u0001\u0002 embedded font bytes");
        parts.put("word/theme/theme1.xml", "<a:theme  xmlns:a='x' ><!-- as it was --></a:theme>");
        byte[] template = zip(parts);
        byte[] filled = fill(template, filing());
        assertThat(part(filled, "word/fonts/font1.odttf")).isEqualTo(part(template, "word/fonts/font1.odttf"));
        assertThat(part(filled, "word/theme/theme1.xml")).isEqualTo(part(template, "word/theme/theme1.xml"));
    }

    // ------------------------------------------------------------------ the ready-made template

    @Test
    void theStarterTemplatePassesItsOwnCheckAndFillsWithoutAMarkerLeft() throws IOException {
        for (MarkerCatalog catalog : List.of(formCatalog(), roundCatalog(true), roundCatalog(false))) {
            byte[] starter = StarterTemplate.build(catalog, catalog.round() ? List.of("پمپ", "فن") : List.of());
            var inspected = inspector.inspect(starter, catalog);
            assertThat(inspected.warnings()).isEmpty();
            byte[] filled = fill(inspected.content(), catalog.round() ? round() : filing());
            assertThat(text(documentXml(filled))).doesNotContain("{{").doesNotContain("}}");
            assertThat(open(filled).getTables()).isNotEmpty();
        }
    }

    @Test
    void theStarterListsReadingsWhenAClassHasTooManyParameters() throws IOException {
        List<MarkerCatalog.Question> many = java.util.stream.IntStream.range(0, 12)
                .mapToObj(i -> question("P" + i, "number", "پمپ")).toList();
        MarkerCatalog catalog = new MarkerCatalog(true, true, "بازدید", List.of(), many, Set.of("پمپ"));
        byte[] starter = StarterTemplate.build(catalog, List.of("پمپ"));
        assertThat(text(documentXml(starter))).contains("{{reading.value:3}}").doesNotContain("{{P0}}");
        assertThat(inspector.inspect(starter, catalog).warnings()).isEmpty();
    }

    // ------------------------------------------------------------------ what an upload is refused for

    @Test
    void aMistypedMarkerIsRefusedWithTheNearestName() {
        assertRefused(docx(p("{{Presure}}")), "{{Presure}} شناخته نشد. منظورتان {{Pressure}} بود؟");
        assertRefused(docx(p("{{form.submitedAt}}")), "منظورتان {{form.submittedAt}} بود؟");
        assertRefused(docx(p("{{Type.is:گرن}}")), "از گزینه‌های این پرسش نیست");
        assertRefused(docx(p("{{form.id")), "درست بسته نشده");
        assertRefused(docx(p("متن بدون نشانه")), "هیچ نشانه‌ای");
        assertRefused(docx(p("{{Photo:90}}")), "سانتی‌متر");
    }

    @Test
    void repeatedMarkersMustStandInOneKindOfRow() {
        assertRefused(docx(p("{{Parts.name}}")), "باید در یک سطر جدول باشد");
        assertRefused(docx(p("{{#}} {{form.id}}")), "فقط در سطر تکرارشوندهٔ جدول");
        assertRefused(docx(table(row("{{Parts.name}}", "{{question.value}}"))), "برای دو چیز متفاوت");
        assertRefused(docx(table("<w:tr><w:tc>" + p("{{Parts.name}}") + table(row("{{Parts.name}}")) + p("") + "</w:tc></w:tr>")), "جدول تودرتو");
    }

    @Test
    void aRetiredQuestionIsAWarningNotARefusal() {
        assertThat(inspector.inspect(docx(p("{{Old}}")), formCatalog()).warnings()).singleElement().asString().contains("غیرفعال");
    }

    @Test
    void contentThatRunsOrFetchesIsRefused() {
        for (String part : List.of("word/vbaProject.bin", "word/embeddings/oleObject1.bin", "word/activeX/activeX1.xml")) {
            Map<String, String> parts = parts(p("{{form.id}}"));
            parts.put(part, "x");
            assertRefused(zip(parts), "");
        }
        Map<String, String> linked = parts(p("{{form.id}}"));
        linked.put("word/_rels/document.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"r1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"http://10.0.0.9/x.png\" TargetMode=\"External\"/></Relationships>");
        assertRefused(zip(linked), "بیرون از خودش پیوند");
        assertRefused(docx(p("{{form.id}}") + "<w:p><w:r><w:instrText> INCLUDE</w:instrText></w:r><w:r><w:instrText>PICTURE \"\\\\\\\\host\\\\x\" </w:instrText></w:r></w:p>"),
                "از جای دیگری می‌خواند");
        assertRefused(docx(p("{{form.id}}") + "<w:altChunk/>"), "سند دیگر درج شده");
        Map<String, String> entity = parts("");
        entity.put("word/document.xml", "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><w:document " + W + "><w:body>" + p("{{form.id}}&e;") + "</w:body></w:document>");
        assertRefused(zip(entity), "ناسالم");
        assertRefused("not a zip".getBytes(StandardCharsets.UTF_8), "docx");
    }

    /** Issue R-50: a field runs wherever it stands, so every part is looked at and not only the printed ones. */
    @Test
    void aFieldThatFetchesIsRefusedInAnyPart() {
        String field = "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText> INCLUDE</w:instrText></w:r></w:p>"
                + "<w:p><w:r><w:instrText>PICTURE \"http://10.0.0.9/x\" </w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>";
        String simple = "<w:p><w:fldSimple w:instr=\"INCLUDETEXT x\"/></w:p>";
        for (String part : List.of("word/comments.xml", "word/glossary/document.xml", "word/heading-of-ours.xml",
                "word/header1.xml", "customXml/item1.xml")) {
            for (String content : List.of(field, simple)) {
                Map<String, String> parts = parts(p("{{form.id}}"));
                parts.put(part, "<w:x " + W + ">" + content + "</w:x>");
                assertRefused(zip(parts), "از جای دیگری می‌خواند");
            }
            Map<String, String> inserted = parts(p("{{form.id}}"));
            inserted.put(part, "<w:x " + W + "><w:altChunk/></w:x>");
            assertRefused(zip(inserted), "سند دیگر درج شده");
        }
        // A header by its declared type, under a picture's name.
        Map<String, String> disguised = parts(p("{{form.id}}"));
        disguised.put("word/media/image1.png", "<w:hdr " + W + ">" + field + "</w:hdr>");
        disguised.computeIfPresent("[Content_Types].xml", (name, types) -> types.replace("</Types>",
                "<Override PartName=\"/Word/Media/image1.png\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\"/></Types>"));
        assertRefused(zip(disguised), "از جای دیگری می‌خواند");
    }

    @Test
    void anOrdinaryFieldAndADrawingWithADoctypeAreKept() throws IOException {
        Map<String, String> parts = parts(p("{{form.id}}"));
        parts.put("word/footer1.xml", "<w:ftr " + W + "><w:p><w:fldSimple w:instr=\" PAGE \"/></w:p>"
                + "<w:p><w:r><w:instrText>HYPERLINK \"https://plant.local\"</w:instrText></w:r></w:p></w:ftr>");
        parts.put("word/media/image1.svg", "<!DOCTYPE svg><svg xmlns='x'/>");
        parts.computeIfPresent("[Content_Types].xml", (name, types) -> types.replace("</Types>",
                "<Default Extension=\"svg\" ContentType=\"image/svg+xml\"/></Types>"));
        byte[] stored = inspector.inspect(zip(parts), formCatalog()).content();
        assertThat(part(stored, "word/media/image1.svg")).isEqualTo("<!DOCTYPE svg><svg xmlns='x'/>");
    }

    /** Issue R-50: Word opens the body the package names, so a clean decoy must not be what is checked. */
    @Test
    void aFileWhoseBodyIsSomewhereElseIsRefused() {
        Map<String, String> decoy = parts(p("{{form.id}}"));
        decoy.put("word/document2.xml", decoy.get("word/document.xml"));
        decoy.computeIfPresent("_rels/.rels", (name, rels) -> rels.replace("word/document.xml", "word/document2.xml"));
        assertRefused(zip(decoy), "در جای معمول خود نیست");

        Map<String, String> two = parts(p("{{form.id}}"));
        two.computeIfPresent("_rels/.rels", (name, rels) -> rels.replace("</Relationships>",
                rels.substring(rels.indexOf("<Relationship "), rels.indexOf("</Relationships>")).replace("rId1", "rId2") + "</Relationships>"));
        assertRefused(zip(two), "در جای معمول خود نیست");

        Map<String, String> none = parts(p("{{form.id}}"));
        none.remove("_rels/.rels");
        assertRefused(zip(none), "در جای معمول خود نیست");

        Map<String, String> twins = parts(p("{{form.id}}"));
        twins.put("word/Document.xml", twins.get("word/document.xml"));
        assertRefused(zip(twins), "تکراری");

        // The same place written from the root, as some editors do.
        Map<String, String> rooted = parts(p("{{form.id}}"));
        rooted.computeIfPresent("_rels/.rels", (name, rels) -> rels.replace("word/document.xml", "/word/document.xml"));
        assertThat(inspector.inspect(zip(rooted), formCatalog()).markers()).containsExactly("{{form.id}}");
    }

    @Test
    void theGlossarysOwnTemplateElsewhereIsForgottenToo() throws IOException {
        Map<String, String> parts = parts(p("{{form.id}}"));
        parts.put("word/glossary/settings.xml", "<w:settings " + W + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><w:attachedTemplate r:id=\"rId1\"/></w:settings>");
        parts.put("word/glossary/_rels/settings.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/attachedTemplate\" Target=\"http://host/t.dotx\" TargetMode=\"External\"/></Relationships>");
        byte[] stored = inspector.inspect(zip(parts), formCatalog()).content();
        assertThat(part(stored, "word/glossary/_rels/settings.xml.rels")).doesNotContain("host");
        assertThat(part(stored, "word/glossary/settings.xml")).doesNotContain("attachedTemplate");
    }

    @Test
    void aTemplateElsewhereIsForgottenAndABombIsRefused() throws IOException {
        Map<String, String> parts = parts(p("{{form.id}}"));
        parts.put("word/settings.xml", "<w:settings " + W + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><w:attachedTemplate r:id=\"rId1\"/></w:settings>");
        parts.put("word/_rels/settings.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/attachedTemplate\" Target=\"file:///\\\\host\\t.dotx\" TargetMode=\"External\"/></Relationships>");
        byte[] stored = inspector.inspect(zip(parts), formCatalog()).content();
        assertThat(part(stored, "word/settings.xml")).doesNotContain("attachedTemplate");
        assertThat(part(stored, "word/_rels/settings.xml.rels")).doesNotContain("host");

        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bomb)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            byte[] zeros = new byte[1024 * 1024];
            for (int i = 0; i < 70; i++) {
                zip.write(zeros);
            }
        }
        assertRefused(bomb.toByteArray(), "بزرگ‌تر");
    }

    @Test
    void fontsAreListedWithTheOnesTheFileCarries() {
        Map<String, String> parts = parts("<w:p><w:r><w:rPr><w:rFonts w:ascii=\"Calibri\" w:cs=\"B Nazanin\"/></w:rPr><w:t>{{form.id}}</w:t></w:r></w:p>");
        parts.put("word/fontTable.xml", "<w:fonts " + W + "><w:font w:name=\"B Nazanin\"><w:embedRegular/></w:font></w:fonts>");
        assertThat(inspector.inspect(zip(parts), formCatalog()).fonts()).containsExactly("+B Nazanin", "Calibri");
    }

    // ------------------------------------------------------------------ pictures

    @Test
    void aTurnedPhotoIsPlacedUpright() throws IOException {
        BufferedImage wide = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(wide, "jpeg", jpeg);
        byte[] plain = jpeg.toByteArray();
        byte[] exif = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
                1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0};
        byte[] turned = new byte[plain.length + exif.length];
        System.arraycopy(plain, 0, turned, 0, 2);
        System.arraycopy(exif, 0, turned, 2, exif.length);
        System.arraycopy(plain, 2, turned, 2 + exif.length, plain.length - 2);
        WordImages.Prepared upright = new WordImages().prepare(turned);
        assertThat(upright).isNotNull();
        assertThat(List.of(upright.width(), upright.height())).containsExactly(20, 40);
        assertThat(new WordImages().prepare(plain).width()).isEqualTo(40);
    }

    @Test
    void theValueColumnOfAParameterRowIsThatRowsOwnValue() throws IOException {
        PrintDocument filing = filing(new Answer("Readings", "پارامترها", "", Kind.GROUP, "", null, null, null, null,
                new Group(true, List.of(), List.of(new GroupRow("Ampere", "9", "A", "", Tone.DANGER, Map.of()), new GroupRow("Voltage", "380", "V", "", Tone.NONE, Map.of())))));
        XWPFDocument document = open(fill(docx(table(row("{{#}}{{rows:3}}", "{{Readings.parameter}}", "{{Readings.value}}", "{{Readings.unit}}", "{{Readings.severity}}"))), filing));
        assertThat(document.getTables().getFirst().getRows()).hasSize(3);
        assertThat(document.getTables().getFirst().getRows().stream().map(row -> row.getTableCells().stream().map(cell -> cell.getText()).toList()).toList())
                .containsExactly(List.of("1", "Ampere".transform(WordPrintTest::marked), "9", "A".transform(WordPrintTest::marked), "خطر"),
                        List.of("2", "Voltage".transform(WordPrintTest::marked), "380", "V".transform(WordPrintTest::marked), ""), List.of("3", "", "", "", ""));
    }

    /** Checked in Word itself on 2026-12-23: without the marks a right-to-left run draws 1405/09/26 as 26/09/1405 and -5 as 5-. */
    @Test
    void datesAndSignedNumbersKeepTheirOrderInWord() throws IOException {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("1405/09/26 14:31", marked("1405/09/26 14:31"));
        expected.put("-5.25", marked("-5.25"));
        expected.put("کامبیز صادقی 1405/09/26", "کامبیز صادقی " + marked("1405/09/26"));
        expected.put("از -5 تا 10", "از " + marked("-5") + " تا 10");
        expected.put("واحد OP-UNIT01 پمپ P-0101", "واحد OP-UNIT01 پمپ P-0101");
        expected.put("12.5", "12.5");
        for (Map.Entry<String, String> one : expected.entrySet()) {
            XWPFDocument document = open(fill(docx(p("{{Pressure}}")), filing(answer("Pressure", Kind.TEXT, one.getKey(), List.of()))));
            assertThat(document.getParagraphs().getFirst().getText()).as(one.getKey()).isEqualTo(one.getValue());
        }
    }

    @Test
    void photographsOfTwoAssetsOfOneNameAreToldApartByCode() {
        Answer photo = new Answer("Photo", "تصویر", "", Kind.MEDIA, "", null, null, List.of(new Picture("a", "IMAGE", "image/webp")), null, null);
        Answer other = new Answer("Photo", "تصویر", "", Kind.MEDIA, "", null, null, List.of(new Picture("b", "IMAGE", "image/webp")), null, null);
        PrintDocument round = new PrintDocument(true, 9L, "بازدید", "", null, Map.of(), List.of(), List.of(
                new AssetSheet(1L, "Naphtha Pump", "P-0104A", "", 1L, "پمپ", true, Tone.NONE, "", List.of(Item.answer(photo))),
                new AssetSheet(2L, "Naphtha Pump", "", "", 1L, "پمپ", true, Tone.NONE, "", List.of(Item.answer(other)))));
        assertThat(AssetTables.photos(round)).extracting(AssetTables.Photo::caption)
                .containsExactly("Naphtha Pump · P-0104A · تصویر", "Naphtha Pump · تصویر");
    }

    private static String marked(String text) {
        return "\u200E" + text + "\u200E";
    }

    // ------------------------------------------------------------------ fixtures

    private static Answer answer(String key, Kind kind, String text, List<Picture> files) {
        return new Answer(key, key, "bar", kind, text, Tone.NONE, Set.of(), files, null, null);
    }

    private static PrintDocument filing(Answer... replaced) {
        Map<String, Answer> answers = new LinkedHashMap<>();
        answers.put("Pressure", answer("Pressure", Kind.TEXT, "12.5", List.of()));
        answers.put("Type", new Answer("Type", "نوع", "", Kind.TEXT, "گرم", null, Set.of("گرم"), null, null, null));
        answers.put("Photo", answer("Photo", Kind.MEDIA, "", List.of(new Picture("photo", "IMAGE", "image/png"))));
        answers.put("Parts", new Answer("Parts", "قطعات", "", Kind.GROUP, "", null, null, null, null,
                new Group(false, List.of(new Group.Column("name", "نام")), List.of(line("بلبرینگ"), line("کاسه‌نمد")))));
        answers.put("sign", new Answer("sign", "امضای ناظر", "", Kind.SIGNATURE, "", null, null, null,
                new Signature("علی رضایی", "1405/10/02 08:00", "STALE", "امضا پیش از تغییر پاسخ‌ها گرفته شده است",
                        List.of(new Picture("drawing", "IMAGE", "image/png"))), null));
        Arrays.stream(replaced).forEach(answer -> answers.put(answer.key(), answer));
        Map<String, Fact> facts = new LinkedHashMap<>();
        facts.put("form.id", new Fact("شماره", "51"));
        facts.put("form.status", new Fact("وضعیت", "تأییدشده"));
        facts.put("form.unit", new Fact("واحد", "واحد یک"));
        return new PrintDocument(false, 51L, "پرمیت", "تأییدشده", null, facts, answers.values().stream().map(Item::answer).toList(), List.of());
    }

    private static GroupRow line(String name) {
        return new GroupRow("", "", "", "", Tone.NONE, Map.of("name", answer("name", Kind.TEXT, name, List.of())));
    }

    private static PrintDocument round() {
        return new PrintDocument(true, 9L, "بازدید", "تکمیل‌شده", null, Map.of("round.id", new Fact("شماره", "9")), List.of(), List.of(
                asset("پمپ ۱", "پمپ", new Answer("Pressure", "فشار", "bar", Kind.TEXT, "3.1", Tone.NONE, null, null, null, null)),
                asset("پمپ ۲", "پمپ", new Answer("Pressure", "فشار", "bar", Kind.TEXT, "9.9", Tone.DANGER, null, null, null, null)),
                asset("فن ۱", "فن", new Answer("Temp", "دما", "C", Kind.TEXT, "40", Tone.NONE, null, null, null, null))));
    }

    private static AssetSheet asset(String name, String className, Answer answer) {
        return new AssetSheet((long) name.hashCode(), name, "", "", 1L, className, true, answer.tone(), "", List.of(Item.answer(answer)));
    }

    private static MarkerCatalog.Question question(String key, String type, String group) {
        return new MarkerCatalog.Question(key, key, type, List.of(), true, false, List.of(), group);
    }

    private static MarkerCatalog formCatalog() {
        return new MarkerCatalog(false, true, "پرمیت", List.of(question("Pressure", "number", ""),
                new MarkerCatalog.Question("Type", "نوع", "select", List.of("گرم", "سرد"), true, false, List.of(), ""),
                question("Photo", "image", ""), question("sign", "signature", ""),
                new MarkerCatalog.Question("Old", "قدیمی", "text", List.of(), false, false, List.of(), ""),
                new MarkerCatalog.Question("Parts", "قطعات", "lines", List.of(), true, false,
                        List.of(new MarkerCatalog.Column("name", "نام", "text")), "")), List.of(), Set.of());
    }

    private static MarkerCatalog roundCatalog(boolean strict) {
        return new MarkerCatalog(true, strict, "بازدید", List.of(), List.of(question("Pressure", "number", "پمپ"),
                question("Temp", "number", "فن")), Set.of("پمپ", "فن"));
    }

    private void assertRefused(byte[] content, String saying) {
        assertThatThrownBy(() -> inspector.inspect(content, formCatalog()))
                .isInstanceOf(RejectedTemplateException.class).hasMessageContaining(saying);
    }

    private byte[] fill(byte[] template, PrintDocument document) {
        return filler.fill(template, new WordFiller.Job(document, Map.of("org.name", "سازمان نمونه"), png(), picture -> png(), 60));
    }

    private static byte[] png() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String p(String text) {
        return "<w:p><w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r></w:p>";
    }

    private static String row(String... cells) {
        StringBuilder row = new StringBuilder("<w:tr>");
        for (String cell : cells) {
            row.append("<w:tc>").append(p(cell)).append("</w:tc>");
        }
        return row.append("</w:tr>").toString();
    }

    private static String table(String... rows) {
        return "<w:tbl>" + String.join("", rows) + "</w:tbl>";
    }

    private static Map<String, String> parts(String body) {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
        parts.put("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" "
                + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
        parts.put("word/document.xml", "<w:document " + W + "><w:body>" + body + "</w:body></w:document>");
        return parts;
    }

    private static byte[] docx(String body) {
        return zip(parts(body));
    }

    private static byte[] zip(Map<String, String> parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static String part(byte[] docx, String name) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals(name)) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("No part " + name);
    }

    private static String documentXml(byte[] docx) throws IOException {
        return part(docx, "word/document.xml");
    }

    /** The words of the part in order. */
    private static String text(String xml) {
        StringBuilder text = new StringBuilder();
        var matcher = java.util.regex.Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>").matcher(xml);
        while (matcher.find()) {
            text.append(matcher.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&"));
        }
        return text.toString();
    }

    private static XWPFDocument open(byte[] docx) throws IOException {
        return new XWPFDocument(new ByteArrayInputStream(docx));
    }

    private static List<String> cells(XWPFTable table, int row) {
        return table.getRow(row).getTableCells().stream().map(cell -> cell.getText().trim()).toList();
    }
}
