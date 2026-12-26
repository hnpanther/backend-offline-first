package com.hnp.backendofflinefirst.printing.word;

import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static com.hnp.backendofflinefirst.printing.word.WordPackage.W;

/**
 * Judges an uploaded Word template once, so that filling it later cannot fail on the template: what the
 * file may not carry (macros, embedded objects, anything it would fetch from elsewhere) and what its
 * markers name. An unknown marker is refused here rather than printed empty on a real document.
 */
@Component
public class WordTemplateInspector {

    /** @param content the file to store: the upload without its link to a template elsewhere */
    public record Inspected(byte[] content, List<String> markers, List<String> fonts, List<String> warnings) {
    }

    private static final Pattern SAFE_LINK = Pattern.compile("^(https?|mailto):.*", Pattern.CASE_INSENSITIVE);

    public Inspected inspect(byte[] content, MarkerCatalog catalog) {
        WordPackage file = WordPackage.open(content);
        refuseActiveContent(file);
        requireOrdinaryBody(file);
        for (String part : file.xmlParts()) {
            WordFields.refuseFetching(file.bytes(part));
        }
        dropAttachedTemplate(file);

        List<String> problems = new ArrayList<>();
        Set<String> warnings = new LinkedHashSet<>();
        Set<String> names = new LinkedHashSet<>();
        for (String part : file.textParts()) {
            org.w3c.dom.Document document = file.xml(part);
            // A content control bound to the file's own properties would put its old text back on opening.
            for (Element binding : WordPackage.words(document, "dataBinding")) {
                binding.getParentNode().removeChild(binding);
            }
            check(document, catalog, problems, warnings, names);
        }
        if (names.isEmpty() && problems.isEmpty()) {
            problems.add("در این فایل هیچ نشانه‌ای مثل {{form.id}} پیدا نشد؛ سندی که با آن ساخته شود خالی از اطلاعات خواهد بود.");
        }
        if (!problems.isEmpty()) {
            throw new RejectedTemplateException(problems.stream().distinct().limit(12).toList());
        }
        return new Inspected(file.write(), List.copyOf(names), fonts(file), List.copyOf(warnings));
    }

    // ------------------------------------------------------------------ safety

    private static void refuseActiveContent(WordPackage file) {
        String types = new String(file.bytes(WordPackage.CONTENT_TYPES), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        if (types.contains("macroenabled") || types.contains("vbaproject") || types.contains("activex")
                || types.contains("oleobject")) {
            throw new RejectedTemplateException("فایل ورد ماکرو یا شیء فعال دارد. آن را حذف و با قالب docx ذخیره کنید.");
        }
        for (String name : file.names()) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.contains("vbaproject") || lower.contains("/activex/") || lower.contains("/embeddings/")
                    || lower.endsWith(".exe") || lower.endsWith(".dll")) {
                throw new RejectedTemplateException("داخل فایل ورد یک شیء یا فایل دیگر جاسازی شده است. آن را حذف کنید.");
            }
            if (!lower.endsWith(".rels")) {
                continue;
            }
            for (Element link : WordPackage.elements(file.xml(name), WordPackage.RELATIONSHIPS, "Relationship")) {
                if (!"External".equalsIgnoreCase(link.getAttribute("TargetMode"))) {
                    continue;
                }
                String type = link.getAttribute("Type");
                boolean allowed = type.endsWith("/attachedTemplate")
                        || (type.endsWith("/hyperlink") && SAFE_LINK.matcher(link.getAttribute("Target")).matches());
                if (!allowed) {
                    throw new RejectedTemplateException("فایل ورد به فایل یا تصویری بیرون از خودش پیوند دارد. تصویرها را داخل فایل درج کنید (نه به‌صورت پیوند).");
                }
            }
        }
    }

    /**
     * The body Word opens is the one the package names, not the one called {@code document.xml}. A file
     * that names another one would be checked on a page nobody sees (issue R-50).
     */
    private static void requireOrdinaryBody(WordPackage file) {
        List<Element> bodies = !file.has("_rels/.rels") ? List.of()
                : WordPackage.elements(file.xml("_rels/.rels"), WordPackage.RELATIONSHIPS, "Relationship").stream()
                .filter(link -> link.getAttribute("Type").endsWith("/officeDocument")).toList();
        if (bodies.size() != 1 || !WordPackage.MAIN.equals(WordPackage.partName(bodies.getFirst().getAttribute("Target")))) {
            throw new RejectedTemplateException("متن اصلی این فایل ورد در جای معمول خود نیست. فایل را در Word باز و دوباره با قالب docx ذخیره کنید.");
        }
    }

    /**
     * Word would look for that other template on every opening — a network request from the reader's
     * machine. The glossary has settings of its own, so every part's links are looked at.
     */
    private static void dropAttachedTemplate(WordPackage file) {
        for (String rels : file.names()) {
            if (!rels.toLowerCase(Locale.ROOT).endsWith(".rels")) {
                continue;
            }
            boolean dropped = false;
            for (Element link : WordPackage.elements(file.xml(rels), WordPackage.RELATIONSHIPS, "Relationship")) {
                if (link.getAttribute("Type").endsWith("/attachedTemplate")) {
                    link.getParentNode().removeChild(link);
                    dropped = true;
                }
            }
            String owner = rels.replaceFirst("(?i)_rels/([^/]+)\\.rels$", "$1");
            if (dropped && file.has(owner)) {
                for (Element element : WordPackage.words(file.xml(owner), "attachedTemplate")) {
                    element.getParentNode().removeChild(element);
                }
            }
        }
    }

    // ------------------------------------------------------------------ markers

    private static void check(org.w3c.dom.Document document, MarkerCatalog catalog, List<String> problems,
                              Set<String> warnings, Set<String> names) {
        Set<Element> repeating = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        java.util.function.Predicate<Marker> isGroup = marker -> isGroup(marker, catalog);
        for (Element row : WordPackage.words(document, "tr")) {
            List<WordText.Found> markers = WordRows.markersOf(row, catalog.round());
            Set<String> kinds = WordRows.kinds(markers, isGroup);
            if (kinds.size() > 1) {
                // A layout table around the real one sees both; only the innermost row counts.
                if (WordPackage.words(row, "tr").isEmpty()) {
                    problems.add("یک سطر جدول برای دو چیز متفاوت تکرار می‌شود (" + markers.getFirst().raw()
                            + " …). هر کدام را در سطر جدا بگذارید.");
                }
                continue;
            }
            if (WordRows.of(markers, isGroup).kind() != WordRows.Kind.NONE) {
                if (!WordPackage.words(row, "tr").isEmpty()) {
                    if (hasOwnRepeat(row, catalog, isGroup)) {
                        problems.add("سطر تکرارشونده‌ای که " + markers.getFirst().raw() + " در آن است جدول تودرتو دارد. جدول داخلی را بردارید.");
                    }
                    continue;
                }
                repeating.add(row);
            }
        }
        for (Element paragraph : WordPackage.words(document, "p")) {
            Element row = nearest(paragraph, repeating);
            WordRows rows = row == null ? new WordRows(WordRows.Kind.NONE, null, 0, null)
                    : WordRows.of(WordRows.markersOf(row, catalog.round()), isGroup);
            for (WordText.Found found : WordText.markersIn(paragraph, catalog.round())) {
                names.add(Marker.clean(found.raw()));
                String problem = problemOf(found, catalog, rows, warnings);
                if (problem != null) {
                    problems.add(problem);
                }
            }
            String text = Marker.IN_TEXT.matcher(WordText.join(WordText.textsOf(paragraph))).replaceAll("");
            if (text.contains("{{") || text.contains("}}")) {
                problems.add("یک نشانه درست بسته نشده است: «" + excerpt(text) + "». هر نشانه باید در یک پاراگراف و به شکل {{نام}} باشد.");
            }
        }
    }

    /** Whether a marker of the repetition stands in this row itself and not only in a table inside it. */
    private static boolean hasOwnRepeat(Element row, MarkerCatalog catalog, java.util.function.Predicate<Marker> isGroup) {
        return WordPackage.words(row, "p").stream()
                .filter(paragraph -> WordPackage.ancestor(paragraph, "tr") == row)
                .anyMatch(paragraph -> WordRows.of(WordText.markersIn(paragraph, catalog.round()), isGroup).kind() != WordRows.Kind.NONE);
    }

    private static Element nearest(Element paragraph, Set<Element> rows) {
        for (Element row = WordPackage.ancestor(paragraph, "tr"); row != null; row = WordPackage.ancestor(row, "tr")) {
            if (rows.contains(row)) {
                return row;
            }
        }
        return null;
    }

    static boolean isGroup(Marker marker, MarkerCatalog catalog) {
        if (marker.scope() != Marker.Scope.DOTTED) {
            return false;
        }
        MarkerCatalog.Question question = catalog.question(marker.name());
        return question == null || question.lines();
    }

    private static String problemOf(WordText.Found found, MarkerCatalog catalog, WordRows rows, Set<String> warnings) {
        Marker marker = found.marker();
        String raw = found.raw();
        boolean repeated = rows.kind() != WordRows.Kind.NONE;
        switch (marker.scope()) {
            case FACT -> {
                if (!catalog.knowsFact(marker.name())) {
                    return unknown(raw, marker.name(), catalog);
                }
            }
            case ASSET -> {
                if (rows.kind() != WordRows.Kind.ASSETS) {
                    return raw + " باید در یک سطر جدول باشد تا برای هر تجهیز تکرار شود.";
                }
            }
            case QUESTION -> {
                if (rows.kind() != WordRows.Kind.QUESTIONS) {
                    return raw + " باید در یک سطر جدول باشد.";
                }
            }
            case READING -> {
                if (rows.kind() != WordRows.Kind.READINGS) {
                    return raw + " باید در یک سطر جدول باشد.";
                }
            }
            case ROW_NUMBER -> {
                if (!repeated) {
                    return "{{#}} فقط در سطر تکرارشوندهٔ جدول معنی دارد.";
                }
            }
            case LEAST_ROWS -> {
                if (!repeated) {
                    return raw + " فقط در سطر تکرارشوندهٔ جدول معنی دارد.";
                }
                if (marker.leastRows() < 1 || marker.leastRows() > WordRows.MOST_LEAST_ROWS) {
                    return raw + ": تعداد سطر باید عددی از ۱ تا ۲۰۰ باشد.";
                }
            }
            case CLASS_FILTER -> {
                if (rows.kind() != WordRows.Kind.ASSETS && rows.kind() != WordRows.Kind.READINGS) {
                    return raw + " فقط در سطر تجهیزها معنی دارد.";
                }
                if (catalog.classNames().stream().noneMatch(name -> WordFiller.loose(name).equals(WordFiller.loose(marker.argument())))) {
                    return raw + ": کلاسی با این نام وجود ندارد.";
                }
            }
            case DOTTED -> {
                return dotted(marker, raw, catalog, rows, warnings);
            }
            case ANSWER -> {
                return answer(marker, raw, catalog, rows, warnings);
            }
        }
        return badSize(marker, raw);
    }

    private static String dotted(Marker marker, String raw, MarkerCatalog catalog, WordRows rows, Set<String> warnings) {
        MarkerCatalog.Question group = catalog.question(marker.name());
        if (group == null || !group.lines()) {
            return softly(raw, marker.name() + "." + marker.column(), catalog, warnings);
        }
        boolean known = group.columns().stream().anyMatch(column -> column.key().equalsIgnoreCase(marker.column()))
                || (group.parameterGroup() && MarkerCatalog.PARAMETER_COLUMNS.containsKey(marker.column().toLowerCase(Locale.ROOT)));
        if (!known) {
            return softly(raw, marker.name() + "." + marker.column(), catalog, warnings);
        }
        if (rows.kind() != WordRows.Kind.GROUP) {
            return raw + " ستون یک جدول تکرارشونده است و باید در یک سطر جدول باشد.";
        }
        return badSize(marker, raw);
    }

    private static String answer(Marker marker, String raw, MarkerCatalog catalog, WordRows rows, Set<String> warnings) {
        MarkerCatalog.Question question = rows.kind() == WordRows.Kind.ASSETS && catalog.assetQuestion(marker.name()) != null
                ? catalog.assetQuestion(marker.name()) : catalog.question(marker.name());
        if (question == null) {
            if (catalog.assetQuestion(marker.name()) != null) {
                return raw + " پارامتر تجهیز است و باید در سطری از جدول باشد که {{asset.name}} هم در آن است.";
            }
            if (rows.kind() == WordRows.Kind.ASSETS) {
                // An asset may carry parameters of its own that no class defines.
                String nearest = catalog.nearest(marker.name());
                warnings.add(raw + " پارامتر هیچ کلاسی نیست؛ فقط برای تجهیزی که این پارامتر را دارد چاپ می‌شود."
                        + (nearest == null ? "" : " اگر منظورتان {{" + nearest + "}} بود، فایل را اصلاح کنید."));
                return null;
            }
            return softly(raw, marker.name(), catalog, warnings);
        }
        if (!question.active()) {
            warnings.add("پرسش «" + question.label() + "» (" + question.key() + ") غیرفعال است؛ در سندهای تازه خالی چاپ می‌شود.");
        }
        if ("is".equals(marker.property())) {
            if (marker.argument() == null || marker.argument().isBlank()) {
                return raw + ": پس از is نام گزینه را بنویسید، مثل {{" + question.key() + ".is:گزینه}}.";
            }
            if (!question.options().isEmpty() && question.options().stream()
                    .noneMatch(option -> WordFiller.loose(option).equals(WordFiller.loose(marker.argument())))) {
                return raw + ": «" + marker.argument() + "» از گزینه‌های این پرسش نیست.";
            }
            return null;
        }
        return badSize(marker, raw);
    }

    /** An unknown question: an error where the questions are known, a warning where each record has its own. */
    private static String softly(String raw, String name, MarkerCatalog catalog, Set<String> warnings) {
        if (catalog.strict()) {
            return unknown(raw, name, catalog);
        }
        warnings.add(raw + " در لاگ‌شیتی که پرسشی با این کلید ندارد خالی چاپ می‌شود.");
        return null;
    }

    private static String unknown(String raw, String name, MarkerCatalog catalog) {
        String nearest = catalog.nearest(name);
        return raw + " شناخته نشد." + (nearest == null ? "" : " منظورتان {{" + nearest + "}} بود؟");
    }

    private static String badSize(Marker marker, String raw) {
        if (marker.argument() == null || marker.scope() == Marker.Scope.LEAST_ROWS || marker.scope() == Marker.Scope.CLASS_FILTER) {
            return null;
        }
        double width = marker.centimetres(6);
        return width >= 1 && width <= 27 ? null : raw + ": پس از دونقطه عرض تصویر را به سانتی‌متر بنویسید (۱ تا ۲۷).";
    }

    private static String excerpt(String text) {
        int at = Math.max(0, Math.max(text.indexOf("{{"), text.indexOf("}}")) - 10);
        return text.substring(at, Math.min(text.length(), at + 40)).trim();
    }

    // ------------------------------------------------------------------ fonts

    /** Every font the file names, with a leading {@code +} when the file carries the font itself. */
    private static List<String> fonts(WordPackage file) {
        Set<String> used = new TreeSet<>();
        List<String> sources = new ArrayList<>(file.textParts());
        sources.add("word/styles.xml");
        for (String part : sources) {
            if (!file.has(part)) {
                continue;
            }
            for (Element fonts : WordPackage.words(file.xml(part), "rFonts")) {
                for (String attribute : List.of("ascii", "hAnsi", "cs")) {
                    String name = fonts.getAttributeNS(W, attribute).trim();
                    if (!name.isEmpty() && name.length() <= 80) {
                        used.add(name);
                    }
                }
            }
        }
        Set<String> carried = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (file.has("word/fontTable.xml")) {
            for (Element font : WordPackage.words(file.xml("word/fontTable.xml"), "font")) {
                if (!WordPackage.words(font, "embedRegular").isEmpty()) {
                    carried.add(font.getAttributeNS(W, "name"));
                }
            }
        }
        return used.stream().limit(40).map(name -> carried.contains(name) ? "+" + name : name).toList();
    }
}
