package com.hnp.backendofflinefirst.printing.word;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A ready-made Word file for one owner with every marker already in its place, so an administrator
 * starts by moving and styling rather than by typing keys. It passes the same check as any upload.
 */
public final class StarterTemplate {

    /** Classes with more simple parameters than this do not fit a page as columns; they are listed instead. */
    private static final int MOST_COLUMNS = 6;
    private static final int MOST_CLASSES = 6;
    private static final String FONT = "Tahoma";

    private final StringBuilder body = new StringBuilder();

    private StarterTemplate() {
    }

    /** @param classes the classes the owner's rounds really hold, in order; empty for a form */
    public static byte[] build(MarkerCatalog catalog, List<String> classes) {
        StarterTemplate template = new StarterTemplate();
        template.head(catalog);
        template.questions(catalog.questions().stream().filter(MarkerCatalog.Question::active).toList());
        if (catalog.round() && !classes.isEmpty()) {
            template.assets(catalog, classes);
        }
        return template.file();
    }

    private void head(MarkerCatalog catalog) {
        paragraph("{{org.logo:2.5}}", 20, false, "center");
        paragraph("{{org.name}}", 22, true, "center");
        paragraph(catalog.round() ? "{{round.title}}" : "{{form.title}}", 30, true, "center");
        List<String[]> facts = new ArrayList<>();
        if (catalog.round()) {
            facts.add(new String[]{"شماره", "{{round.id}}", "وضعیت", "{{round.status}}"});
            facts.add(new String[]{"واحد مسئول", "{{round.unit}}", "انجام‌دهنده", "{{round.operator}}"});
            facts.add(new String[]{"زمان تکمیل", "{{round.completedAt}}", "تأییدکننده", "{{round.approver}}"});
            facts.add(new String[]{"تعداد تجهیز", "{{round.assetCount}}", "تجهیز ثبت‌شده", "{{round.readCount}}"});
        } else {
            facts.add(new String[]{"شماره ثبت", "{{form.id}}", "وضعیت", "{{form.status}}"});
            facts.add(new String[]{"واحد ثبت‌کننده", "{{form.unit}}", "ثبت‌کننده", "{{form.reporter}}"});
            facts.add(new String[]{"زمان ثبت نهایی", "{{form.submittedAt}}", "تأییدکننده", "{{form.approver}}"});
        }
        facts.add(new String[]{"کد سند", "{{document.code}}", "بازنگری", "{{document.revision}}"});
        table(null, facts, true);
    }

    private void questions(List<MarkerCatalog.Question> questions) {
        List<String[]> simple = new ArrayList<>();
        for (MarkerCatalog.Question question : questions) {
            if (question.lines() || question.signature()) {
                continue;
            }
            String unit = "number".equals(question.dataType()) || "calculated".equals(question.dataType())
                    ? " {{" + question.key() + ".unit}}" : "";
            simple.add(new String[]{question.label(), "{{" + question.key() + "}}" + unit});
        }
        if (!simple.isEmpty()) {
            heading("پاسخ‌ها");
            table(null, simple, true);
        }
        for (MarkerCatalog.Question group : questions) {
            if (group.lines()) {
                heading(group.label());
                groupTable(group);
            }
        }
        List<MarkerCatalog.Question> signatures = questions.stream().filter(MarkerCatalog.Question::signature).toList();
        for (int from = 0; from < signatures.size(); from += 3) {
            List<MarkerCatalog.Question> together = signatures.subList(from, Math.min(from + 3, signatures.size()));
            if (from == 0) {
                heading("امضاها");
            }
            table(together.stream().map(MarkerCatalog.Question::label).toArray(String[]::new), List.of(
                    together.stream().map(s -> "{{" + s.key() + ":4}}").toArray(String[]::new),
                    together.stream().map(s -> "{{" + s.key() + ".signer}} {{" + s.key() + ".signedAt}}").toArray(String[]::new)), false);
        }
    }

    private void groupTable(MarkerCatalog.Question group) {
        List<String> heads = new ArrayList<>(List.of("ردیف"));
        List<String> cells = new ArrayList<>(List.of("{{#}}"));
        if (group.parameterGroup()) {
            MarkerCatalog.PARAMETER_COLUMNS.forEach((column, label) -> {
                heads.add(label);
                cells.add("{{" + group.key() + "." + column + "}}");
            });
        }
        for (MarkerCatalog.Column column : group.columns()) {
            heads.add(column.label());
            cells.add("{{" + group.key() + "." + column.key() + ("image".equals(column.dataType()) ? ":3" : "") + "}}");
        }
        table(heads.toArray(String[]::new), List.<String[]>of(cells.toArray(String[]::new)), false);
    }

    private void assets(MarkerCatalog catalog, List<String> classes) {
        Map<String, List<MarkerCatalog.Question>> simple = new LinkedHashMap<>();
        for (String name : classes) {
            simple.put(name, catalog.assetQuestions().stream()
                    .filter(q -> q.active() && q.group().equals(name) && !q.image() && !q.signature()
                            && !"audio".equals(q.dataType()) && !"video".equals(q.dataType())).toList());
        }
        boolean fits = classes.size() <= MOST_CLASSES
                && simple.values().stream().allMatch(list -> !list.isEmpty() && list.size() <= MOST_COLUMNS);
        if (!fits) {
            heading("قرائت تجهیزها");
            table(new String[]{"ردیف", "تجهیز", "پارامتر", "مقدار", "واحد", "وضعیت"}, List.<String[]>of(new String[]{
                    "{{#}}", "{{reading.asset}} {{reading.code}}", "{{reading.label}}", "{{reading.value:3}}", "{{reading.unit}}", "{{reading.status}}"}), false);
            return;
        }
        simple.forEach((name, parameters) -> {
            heading("تجهیزها — " + name);
            List<String> heads = new ArrayList<>(List.of("ردیف", "تجهیز"));
            List<String> cells = new ArrayList<>(List.of("{{#}}", "{{asset.name}} {{asset.code}}{{assets:" + name + "}}"));
            for (MarkerCatalog.Question parameter : parameters) {
                heads.add(parameter.label());
                cells.add("{{" + parameter.key() + "}}");
            }
            heads.add("وضعیت");
            cells.add("{{asset.status}}");
            table(heads.toArray(String[]::new), List.<String[]>of(cells.toArray(String[]::new)), false);
        });
    }

    // ------------------------------------------------------------------ WordprocessingML

    private void heading(String text) {
        paragraph(text, 22, true, "start");
    }

    private void paragraph(String text, int halfPoints, boolean bold, String align) {
        body.append("<w:p><w:pPr><w:bidi/><w:spacing w:before=\"120\" w:after=\"80\"/><w:jc w:val=\"").append(align)
                .append("\"/></w:pPr>").append(run(text, halfPoints, bold)).append("</w:p>");
    }

    private static String run(String text, int halfPoints, boolean bold) {
        return "<w:r><w:rPr>" + (bold ? "<w:b/><w:bCs/>" : "") + "<w:sz w:val=\"" + halfPoints + "\"/><w:szCs w:val=\""
                + halfPoints + "\"/><w:rtl/></w:rPr><w:t xml:space=\"preserve\">" + escape(text) + "</w:t></w:r>";
    }

    /** @param labelled every other cell is a label, for a list of facts */
    private void table(String[] heads, List<String[]> rows, boolean labelled) {
        int columns = heads != null ? heads.length : rows.getFirst().length;
        int[] widths = widths(heads, columns);
        body.append("<w:tbl><w:tblPr><w:bidiVisual/><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>");
        for (String side : List.of("top", "left", "bottom", "right", "insideH", "insideV")) {
            body.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"98A2B3\"/>");
        }
        body.append("</w:tblBorders><w:tblCellMar><w:left w:w=\"80\" w:type=\"dxa\"/><w:right w:w=\"80\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int width : widths) {
            body.append("<w:gridCol w:w=\"").append(width).append("\"/>");
        }
        body.append("</w:tblGrid>");
        if (heads != null) {
            row(heads, widths, i -> true, true);
        }
        for (String[] row : rows) {
            row(row, widths, i -> labelled && i % 2 == 0, false);
        }
        body.append("</w:tbl>");
        paragraph("", 8, false, "start");
    }

    /** A row number needs little; what an asset is called needs more than one reading of it. */
    private static int[] widths(String[] heads, int columns) {
        int[] shares = new int[columns];
        for (int i = 0; i < columns; i++) {
            shares[i] = heads == null ? 4 : switch (heads[i]) {
                case "ردیف" -> 2;
                case "تجهیز" -> 8;
                default -> 4;
            };
        }
        int all = java.util.Arrays.stream(shares).sum();
        return java.util.Arrays.stream(shares).map(share -> 9_600 * share / all).toArray();
    }

    private void row(String[] cells, int[] widths, java.util.function.IntPredicate label, boolean heading) {
        body.append("<w:tr><w:trPr><w:cantSplit/>").append(heading ? "<w:tblHeader/>" : "").append("</w:trPr>");
        for (int i = 0; i < cells.length; i++) {
            body.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(widths[i]).append("\" w:type=\"dxa\"/>")
                    .append(label.test(i) ? "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F2F4F7\"/>" : "")
                    .append("<w:vAlign w:val=\"center\"/></w:tcPr><w:p><w:pPr><w:bidi/><w:spacing w:before=\"40\" w:after=\"40\"/></w:pPr>")
                    .append(run(cells[i], 18, label.test(i))).append("</w:p></w:tc>");
        }
        body.append("</w:tr>");
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private byte[] file() {
        String w = WordPackage.W;
        String head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put(WordPackage.CONTENT_TYPES, head + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                + "<Override PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/></Types>");
        parts.put("_rels/.rels", head + "<Relationships xmlns=\"" + WordPackage.RELATIONSHIPS + "\"><Relationship Id=\"rId1\" Type=\""
                + WordPackage.R + "/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
        parts.put("word/_rels/document.xml.rels", head + "<Relationships xmlns=\"" + WordPackage.RELATIONSHIPS + "\"><Relationship Id=\"rId1\" Type=\""
                + WordPackage.R + "/styles\" Target=\"styles.xml\"/><Relationship Id=\"rId2\" Type=\"" + WordPackage.R + "/footer\" Target=\"footer1.xml\"/></Relationships>");
        parts.put("word/styles.xml", head + "<w:styles xmlns:w=\"" + w + "\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
                + "\" w:hAnsi=\"" + FONT + "\" w:eastAsia=\"" + FONT + "\" w:cs=\"" + FONT + "\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/>"
                + "<w:lang w:val=\"en-US\" w:bidi=\"fa-IR\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style></w:styles>");
        String field = "<w:r><w:rPr><w:sz w:val=\"16\"/><w:rtl/></w:rPr><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> %s </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";
        parts.put("word/footer1.xml", head + "<w:ftr xmlns:w=\"" + w + "\"><w:p><w:pPr><w:bidi/><w:jc w:val=\"center\"/></w:pPr>"
                + run("چاپ: {{print.at}} · {{print.by}} · صفحه ", 16, false) + field.formatted("PAGE") + run(" از ", 16, false)
                + field.formatted("NUMPAGES") + "</w:p></w:ftr>");
        parts.put(WordPackage.MAIN, head + "<w:document xmlns:w=\"" + w + "\" xmlns:r=\"" + WordPackage.R + "\"><w:body>" + body
                + "<w:sectPr><w:footerReference w:type=\"default\" r:id=\"rId2\"/><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
                + "<w:pgMar w:top=\"850\" w:right=\"850\" w:bottom=\"850\" w:left=\"850\" w:header=\"500\" w:footer=\"400\" w:gutter=\"0\"/><w:bidi/></w:sectPr></w:body></w:document>");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException("The starter template could not be built.", e);
        }
        return out.toByteArray();
    }
}
