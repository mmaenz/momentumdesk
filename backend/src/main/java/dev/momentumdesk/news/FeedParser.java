package dev.momentumdesk.news;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minimal RSS 2.0 / Atom 1.0 reader on the JDK DOM parser (DTDs and external entities disabled). */
public final class FeedParser {
    /**
     * fields: text of every direct child element by local name (first occurrence), e.g. "IssueSymbol" for
     * Nasdaq's ndaq:IssueSymbol; categories: all category/term values.
     */
    public record Entry(String title, String link, String summary, Instant published, Map<String, String> fields,
                        List<String> categories) {
        public Entry(String title, String link, String summary, Instant published) {
            this(title, link, summary, published, Map.of(), List.of());
        }

        public String field(String localName) {
            return fields.get(localName);
        }
    }

    private FeedParser() {}

    public static List<Entry> parse(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setExpandEntityReferences(false);
        f.setXIncludeAware(false);
        Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        List<Entry> out = new ArrayList<>();

        NodeList items = doc.getElementsByTagNameNS("*", "item");
        for (int i = 0; i < items.getLength(); i++) {
            Element e = (Element) items.item(i);
            out.add(new Entry(text(e, "title"), text(e, "link"), text(e, "description"),
                    date(first(text(e, "pubDate"), text(e, "date"))), fields(e), categories(e)));
        }
        NodeList entries = doc.getElementsByTagNameNS("*", "entry");
        for (int i = 0; i < entries.getLength(); i++) {
            Element e = (Element) entries.item(i);
            out.add(new Entry(text(e, "title"), atomLink(e), first(text(e, "summary"), text(e, "content")),
                    date(first(text(e, "updated"), text(e, "published"))), fields(e), categories(e)));
        }
        return out;
    }

    private static String text(Element parent, String local) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el && local.equals(el.getLocalName() != null ? el.getLocalName() : el.getTagName())) {
                String t = el.getTextContent();
                return t == null ? null : t.trim();
            }
        }
        return null;
    }

    private static Map<String, String> fields(Element parent) {
        Map<String, String> out = new HashMap<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el) {
                String name = el.getLocalName() != null ? el.getLocalName() : el.getTagName();
                String t = el.getTextContent();
                out.putIfAbsent(name, t == null ? "" : t.trim());
            }
        }
        return out;
    }

    private static List<String> categories(Element parent) {
        List<String> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el && "category".equals(el.getLocalName())) {
                String term = el.getAttribute("term");
                String t = !term.isEmpty() ? term : el.getTextContent();
                if (t != null && !t.isBlank()) out.add(t.trim());
            }
        }
        return out;
    }

    private static String atomLink(Element entry) {
        String fallback = null;
        for (Node n = entry.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el && "link".equals(el.getLocalName())) {
                String rel = el.getAttribute("rel");
                if (rel.isEmpty() || rel.equals("alternate")) return el.getAttribute("href");
                if (fallback == null) fallback = el.getAttribute("href");
            }
        }
        return fallback;
    }

    private static String first(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }

    static Instant date(String s) {
        if (s == null || s.isBlank()) return null;
        String v = s.trim();
        try {
            return ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (Exception ignored) { }
        try {
            return OffsetDateTime.parse(v).toInstant();
        } catch (Exception ignored) { }
        try {
            // e.g. "Wed, 03 Dec 2026 10:00 EST" style zone names
            return ZonedDateTime.parse(v, DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm[:ss] z", java.util.Locale.US)).toInstant();
        } catch (Exception ignored) { }
        return null;
    }

    public static String stripHtml(String html) {
        if (html == null) return null;
        String s = html.replaceAll("(?is)<(script|style|noscript)[^>]*>.*?</\\1>", " ")
                .replaceAll("(?s)<[^>]*>", " ");
        return decodeEntities(s).replaceAll("\\s+", " ").trim();
    }

    /** Named entities common in feeds plus all numeric ones (&#8217; &#x2019;). */
    public static String decodeEntities(String s) {
        if (s == null || s.indexOf('&') < 0) return s;
        StringBuilder out = new StringBuilder(s.length());
        java.util.regex.Matcher m = ENTITY.matcher(s);
        int last = 0;
        while (m.find()) {
            out.append(s, last, m.start());
            String e = m.group(1);
            String rep = switch (e) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                case "nbsp" -> " ";
                case "ndash" -> "–";
                case "mdash" -> "—";
                case "rsquo" -> "’";
                case "lsquo" -> "‘";
                case "rdquo" -> "”";
                case "ldquo" -> "“";
                case "hellip" -> "…";
                case "reg" -> "®";
                case "trade" -> "™";
                case "copy" -> "©";
                default -> {
                    try {
                        int cp = e.startsWith("#x") || e.startsWith("#X") ? Integer.parseInt(e.substring(2), 16)
                                : e.startsWith("#") ? Integer.parseInt(e.substring(1)) : -1;
                        yield cp > 0 && Character.isValidCodePoint(cp) ? new String(Character.toChars(cp)) : m.group();
                    } catch (NumberFormatException ex) {
                        yield m.group();
                    }
                }
            };
            out.append(rep);
            last = m.end();
        }
        return out.append(s.substring(last)).toString();
    }

    private static final java.util.regex.Pattern ENTITY = java.util.regex.Pattern.compile("&(#[xX]?[0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});");
}
