package com.hnp.backendofflinefirst.printing.word;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * A {@code .docx} as its parts. Only the parts a marker may stand in are parsed; every other part —
 * styles, pictures, embedded fonts — is written back byte for byte, so nothing of the administrator's
 * design is lost to a library that does not know it.
 */
final class WordPackage {

    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String CONTENT_TYPES = "[Content_Types].xml";
    static final String MAIN = "word/document.xml";

    private static final int MAX_ENTRIES = 2_000;
    private static final long MAX_UNPACKED = 60L * 1024 * 1024;
    private static final Pattern TEXT_PART = Pattern.compile("word/(document|header\\d*|footer\\d*|footnotes|endnotes)\\.xml");

    private final Map<String, byte[]> parts;
    private final Map<String, Document> parsed = new LinkedHashMap<>();

    private WordPackage(Map<String, byte[]> parts) {
        this.parts = parts;
    }

    static WordPackage open(byte[] content) {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            byte[] buffer = new byte[16 * 1024];
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                if (parts.size() >= MAX_ENTRIES) {
                    throw new RejectedTemplateException("فایل ورد بیش از حد بزرگ یا ناسالم است.");
                }
                ByteArrayOutputStream part = new ByteArrayOutputStream();
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    total += read;
                    if (total > MAX_UNPACKED) {
                        throw new RejectedTemplateException("محتوای باز‌شدهٔ فایل ورد از حد مجاز بزرگ‌تر است.");
                    }
                    part.write(buffer, 0, read);
                }
                // Two names that differ only in case are one part to Word, and which of them it reads
                // is not ours to guess.
                if (!names.add(partName(entry.getName())) || parts.put(entry.getName(), part.toByteArray()) != null) {
                    throw new RejectedTemplateException("فایل ورد ناسالم است: یک بخش آن تکراری است.");
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            if (e instanceof RejectedTemplateException rejected) {
                throw rejected;
            }
            throw new RejectedTemplateException("این فایل ورد باز نشد. فایل را در Word با قالب docx ذخیره کنید.");
        }
        if (!parts.containsKey(CONTENT_TYPES) || !parts.containsKey(MAIN)) {
            throw new RejectedTemplateException("این فایل یک سند ورد با قالب docx نیست.");
        }
        return new WordPackage(parts);
    }

    Iterable<String> names() {
        return List.copyOf(parts.keySet());
    }

    byte[] bytes(String name) {
        return parts.get(name);
    }

    boolean has(String name) {
        return parts.containsKey(name);
    }

    /** The parts that hold text a marker may be in: the body, headers, footers and notes. */
    List<String> textParts() {
        return parts.keySet().stream().filter(name -> TEXT_PART.matcher(name).matches()).toList();
    }

    /**
     * Every part Word reads as XML, whatever it is called: by its name, or by the type the file
     * declares for it — a header may be named {@code word/first.png} and still be a header.
     */
    List<String> xmlParts() {
        Document types = xml(CONTENT_TYPES);
        String namespace = types.getDocumentElement().getNamespaceURI();
        Set<String> declared = new HashSet<>();
        for (Element part : elements(types.getDocumentElement(), namespace, "Override")) {
            if (isXml(part.getAttribute("ContentType"))) {
                declared.add(partName(part.getAttribute("PartName")));
            }
        }
        Set<String> extensions = new HashSet<>(Set.of("xml", "rels"));
        for (Element type : elements(types.getDocumentElement(), namespace, "Default")) {
            if (isXml(type.getAttribute("ContentType"))) {
                extensions.add(type.getAttribute("Extension").toLowerCase(Locale.ROOT));
            }
        }
        return parts.keySet().stream().filter(name -> {
            String part = partName(name);
            return declared.contains(part) || extensions.contains(part.substring(part.lastIndexOf('.') + 1));
        }).toList();
    }

    /** An SVG picture is XML too, but only ever drawn: it is kept as it is, like any other picture. */
    private static boolean isXml(String contentType) {
        String type = contentType.trim().toLowerCase(Locale.ROOT);
        return type.contains("xml") && !type.startsWith("image/");
    }

    /** A part's name as the format compares it: from the root, and without regard to case. */
    static String partName(String name) {
        String path = name.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        return path.startsWith("/") ? path.substring(1) : path;
    }

    /** A part as XML; a change to it is written by {@link #write}. */
    Document xml(String name) {
        return parsed.computeIfAbsent(name, part -> parse(parts.get(part)));
    }

    void put(String name, byte[] content) {
        parts.put(name, content);
        parsed.remove(name);
    }

    static String relationshipsOf(String part) {
        int slash = part.lastIndexOf('/');
        return part.substring(0, slash + 1) + "_rels/" + part.substring(slash + 1) + ".rels";
    }

    /** Adds a picture part and names it from {@code part}; returns the relationship id. */
    String addPicture(String part, int number, byte[] content, String extension) {
        String target = "media/print_" + number + "." + extension;
        parts.put("word/" + target, content);
        declareExtension(extension);
        String rels = relationshipsOf(part);
        if (!parts.containsKey(rels)) {
            put(rels, ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\""
                    + RELATIONSHIPS + "\"/>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        Document document = xml(rels);
        String id = "rIdPrint" + number;
        Element relationship = document.createElementNS(RELATIONSHIPS, "Relationship");
        relationship.setAttribute("Id", id);
        relationship.setAttribute("Type", R + "/image");
        relationship.setAttribute("Target", target);
        document.getDocumentElement().appendChild(relationship);
        return id;
    }

    private void declareExtension(String extension) {
        Document types = xml(CONTENT_TYPES);
        String namespace = types.getDocumentElement().getNamespaceURI();
        for (Element known : elements(types.getDocumentElement(), namespace, "Default")) {
            if (extension.equalsIgnoreCase(known.getAttribute("Extension"))) {
                return;
            }
        }
        Element added = types.createElementNS(namespace, "Default");
        added.setAttribute("Extension", extension);
        added.setAttribute("ContentType", "png".equals(extension) ? "image/png" : "image/jpeg");
        types.getDocumentElement().insertBefore(added, types.getDocumentElement().getFirstChild());
    }

    byte[] write() {
        parsed.forEach((name, document) -> parts.put(name, serialise(document)));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            // Word reads the content types first; some readers insist on it.
            writeEntry(zip, CONTENT_TYPES);
            for (String name : parts.keySet()) {
                if (!name.equals(CONTENT_TYPES)) {
                    writeEntry(zip, name);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("The Word file could not be written.", e);
        }
        return out.toByteArray();
    }

    private void writeEntry(ZipOutputStream zip, String name) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(parts.get(name));
        zip.closeEntry();
    }

    // ------------------------------------------------------------------ XML

    static Document parse(byte[] content) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new Refusing());
            return builder.parse(new ByteArrayInputStream(content));
        } catch (SAXException | IOException e) {
            throw new RejectedTemplateException("یکی از بخش‌های فایل ورد ناسالم است و خوانده نشد.");
        } catch (javax.xml.parsers.ParserConfigurationException e) {
            throw new IllegalStateException("The XML parser is not available.", e);
        }
    }

    private static byte[] serialise(Document document) {
        try {
            TransformerFactory factory = TransformerFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Transformer transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            document.setXmlStandalone(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            transformer.transform(new DOMSource(document), new StreamResult(out));
            return out.toByteArray();
        } catch (javax.xml.transform.TransformerException e) {
            throw new IllegalStateException("A part of the Word file could not be written.", e);
        }
    }

    /** Descendants in document order, copied: the caller changes the tree while it walks them. */
    static List<Element> elements(Node under, String namespace, String name) {
        NodeList found = under instanceof Document document
                ? document.getElementsByTagNameNS(namespace, name)
                : ((Element) under).getElementsByTagNameNS(namespace, name);
        List<Element> elements = new ArrayList<>(found.getLength());
        for (int i = 0; i < found.getLength(); i++) {
            elements.add((Element) found.item(i));
        }
        return elements;
    }

    static List<Element> words(Node under, String name) {
        return elements(under, W, name);
    }

    static boolean isWord(Node node, String name) {
        return node instanceof Element && W.equals(node.getNamespaceURI()) && name.equals(node.getLocalName());
    }

    static Element ancestor(Node node, String name) {
        for (Node up = node.getParentNode(); up != null; up = up.getParentNode()) {
            if (isWord(up, name)) {
                return (Element) up;
            }
        }
        return null;
    }

    private static final class Refusing implements ErrorHandler {
        @Override
        public void warning(SAXParseException e) {
            // A warning is about style; the part is still well formed.
        }

        @Override
        public void error(SAXParseException e) throws SAXException {
            throw e;
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            throw e;
        }
    }
}
