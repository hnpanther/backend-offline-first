package com.hnp.backendofflinefirst.printing.word;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Pattern;

/**
 * Looks in one part of a Word file for what makes Word read something outside the file when it opens
 * it: a field such as {@code INCLUDEPICTURE}, or another document inserted whole.
 *
 * <p>Streamed, because it runs over <b>every</b> XML part and not only the ones a marker may be in
 * (issue R-50). A field in a comment or in the glossary runs as well as one in the body, and a header
 * may have any name. The parts are only read, so they are still written back byte for byte.
 */
final class WordFields {

    private static final Pattern FETCHING = Pattern.compile(
            "\\b(INCLUDEPICTURE|INCLUDETEXT|IMPORT|DDE|DDEAUTO|LINK|DATABASE|MACROBUTTON|RD)\\b", Pattern.CASE_INSENSITIVE);

    private WordFields() {
    }

    static void refuseFetching(byte[] part) {
        // A field's code may be cut over runs and paragraphs, and a field may stand inside another's
        // code, so each open field collects its own text. The outermost entry is for a code that
        // stands outside any field: not valid, and judged all the same.
        Deque<StringBuilder> open = new ArrayDeque<>();
        open.push(new StringBuilder());
        try {
            XMLStreamReader xml = factory().createXMLStreamReader(new ByteArrayInputStream(part));
            while (xml.hasNext()) {
                int event = xml.next();
                if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                    throw unreadable();
                }
                if (event != XMLStreamConstants.START_ELEMENT) {
                    continue;
                }
                switch (xml.getLocalName()) {
                    case "altChunk" -> throw new RejectedTemplateException(
                            "داخل فایل ورد یک سند دیگر درج شده است. متن آن را مستقیم در فایل بگذارید.");
                    case "fldSimple" -> refuse(attribute(xml, "instr"));
                    case "fldChar" -> {
                        String type = attribute(xml, "fldCharType");
                        if ("begin".equals(type)) {
                            open.push(new StringBuilder());
                        } else if ("end".equals(type) && open.size() > 1) {
                            refuse(open.pop());
                        }
                    }
                    case "instrText" -> open.peek().append(xml.getElementText());
                    default -> { }
                }
            }
        } catch (XMLStreamException e) {
            throw unreadable();
        }
        open.forEach(WordFields::refuse);
    }

    private static void refuse(CharSequence code) {
        if (FETCHING.matcher(code).find()) {
            throw new RejectedTemplateException("فایل ورد فیلدی دارد که محتوا را از جای دیگری می‌خواند. آن را حذف کنید.");
        }
    }

    /** By local name: the strict and the transitional format differ only in the namespace. */
    private static String attribute(XMLStreamReader xml, String name) {
        for (int i = 0; i < xml.getAttributeCount(); i++) {
            if (name.equals(xml.getAttributeLocalName(i))) {
                return xml.getAttributeValue(i);
            }
        }
        return "";
    }

    private static RejectedTemplateException unreadable() {
        return new RejectedTemplateException("یکی از بخش‌های فایل ورد ناسالم است و خوانده نشد.");
    }

    private static XMLInputFactory factory() {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return factory;
    }
}
