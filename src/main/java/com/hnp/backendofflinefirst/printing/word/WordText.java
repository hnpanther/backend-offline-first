package com.hnp.backendofflinefirst.printing.word;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;

import static com.hnp.backendofflinefirst.printing.word.WordPackage.W;
import static com.hnp.backendofflinefirst.printing.word.WordPackage.isWord;

/**
 * The text of one paragraph and the markers in it. Word cuts a sentence into runs wherever it likes —
 * after a spelling check, a language change, a correction — so a marker is looked for in the joined
 * text and cut out of whichever runs it lies across.
 */
final class WordText {

    private WordText() {
    }

    /** A marker and where it stands in the paragraph's joined text. */
    record Found(Marker marker, String raw, int start, int end) {
    }

    /** The paragraph's own text elements: not those of a text box anchored in it, which has paragraphs of its own. */
    static List<Element> textsOf(Element paragraph) {
        return WordPackage.words(paragraph, "t").stream()
                .filter(text -> WordPackage.ancestor(text, "p") == paragraph).toList();
    }

    static String join(List<Element> texts) {
        StringBuilder all = new StringBuilder();
        texts.forEach(text -> all.append(text.getTextContent()));
        return all.toString();
    }

    static List<Found> markersIn(Element paragraph, boolean round) {
        String text = join(textsOf(paragraph));
        if (!text.contains("{{")) {
            return List.of();
        }
        List<Found> found = new ArrayList<>();
        Matcher matcher = Marker.IN_TEXT.matcher(text);
        while (matcher.find()) {
            found.add(new Found(Marker.parse(matcher.group(1), round), matcher.group(), matcher.start(), matcher.end()));
        }
        return found;
    }

    /**
     * Cuts the marker out and returns the place for its value: the runs to put before {@code anchor}
     * take the formatting of {@code style}, the run the marker began in.
     */
    static Place cut(Element paragraph, Found marker) {
        Element first = splitAt(paragraph, marker.start());
        splitAt(paragraph, marker.end());
        int position = 0;
        Element anchor = runOf(first);
        for (Element text : textsOf(paragraph)) {
            int length = text.getTextContent().length();
            if (length > 0 && position >= marker.start() && position + length <= marker.end()) {
                text.setTextContent("");
            }
            position += length;
        }
        return new Place(anchor, properties(anchor));
    }

    record Place(Element anchor, Element style) {
        /** A run before the marker's own, dressed like it. */
        Element run() {
            Document document = anchor.getOwnerDocument();
            Element run = document.createElementNS(W, "w:r");
            if (style != null) {
                run.appendChild(style.cloneNode(true));
            }
            anchor.getParentNode().insertBefore(run, anchor);
            return run;
        }
    }

    /**
     * Makes {@code offset} a boundary between two runs and returns the text element that starts there
     * (null at the end of the paragraph).
     */
    private static Element splitAt(Element paragraph, int offset) {
        int position = 0;
        for (Element text : textsOf(paragraph)) {
            String content = text.getTextContent();
            int length = content.length();
            if (length > 0 && offset < position + length) {
                Element run = runOf(text);
                if (offset == position && firstContent(run) == text) {
                    return text;
                }
                return splitRun(run, text, offset - position);
            }
            position += length;
        }
        return null;
    }

    /** Moves everything from {@code at} inside {@code text} on into a new run after this one. */
    private static Element splitRun(Element run, Element text, int at) {
        Element after = (Element) run.cloneNode(false);
        Element properties = properties(run);
        if (properties != null) {
            after.appendChild(properties.cloneNode(true));
        }
        Element rest = (Element) text.cloneNode(false);
        String content = text.getTextContent();
        text.setTextContent(content.substring(0, at));
        rest.setTextContent(content.substring(at));
        preserve(text);
        preserve(rest);
        after.appendChild(rest);
        for (Node next = text.getNextSibling(); next != null; ) {
            Node following = next.getNextSibling();
            after.appendChild(next);
            next = following;
        }
        run.getParentNode().insertBefore(after, run.getNextSibling());
        return rest;
    }

    private static Node firstContent(Element run) {
        for (Node child = run.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element && !isWord(child, "rPr")) {
                return child;
            }
        }
        return null;
    }

    private static Element runOf(Element text) {
        Element run = WordPackage.ancestor(text, "r");
        if (run == null) {
            throw new RejectedTemplateException("ساختار یکی از نشانه‌های فایل ورد پشتیبانی نمی‌شود.");
        }
        return run;
    }

    private static Element properties(Element run) {
        for (Node child = run.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (isWord(child, "rPr")) {
                return (Element) child;
            }
        }
        return null;
    }

    static void preserve(Element text) {
        text.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve");
    }

    static Element textElement(Document document, String content) {
        Element text = document.createElementNS(W, "w:t");
        text.setTextContent(content);
        preserve(text);
        return text;
    }
}
