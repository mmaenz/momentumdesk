package dev.momentumdesk.reports;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;

/**
 * Minimal PDF 1.4 writer: pages with text, lines and filled rectangles in the standard Helvetica fonts
 * (WinAnsiEncoding, nothing embedded). No AWT and no reflection, so it works in a GraalVM native image.
 * Coordinates are in points, measured from the top-left corner.
 */
public final class PdfDocument {
    public static final float A4_LONG = 841.89f, A4_SHORT = 595.28f;

    /** RGB 0-255 */
    public record Color(int r, int g, int b) {
        public static Color hex(int rgb) {
            return new Color(rgb >> 16 & 0xff, rgb >> 8 & 0xff, rgb & 0xff);
        }

        String op(String o) {
            return String.format(Locale.ROOT, "%.3f %.3f %.3f %s", r / 255f, g / 255f, b / 255f, o);
        }
    }

    public final class Page {
        final float width, height;
        final ByteArrayOutputStream content = new ByteArrayOutputStream();

        Page(float width, float height) {
            this.width = width;
            this.height = height;
        }

        public float width() {
            return width;
        }

        public float height() {
            return height;
        }

        private void ops(String s) {
            content.writeBytes(s.getBytes(StandardCharsets.US_ASCII));
            content.write('\n');
        }

        public void rect(float x, float y, float w, float h, Color fill) {
            ops("q " + fill.op("rg") + " " + f(x) + " " + f(height - y - h) + " " + f(w) + " " + f(h) + " re f Q");
        }

        public void line(float x1, float y1, float x2, float y2, float lineWidth, Color color) {
            ops("q " + color.op("RG") + " " + f(lineWidth) + " w " + f(x1) + " " + f(height - y1) + " m " + f(x2) + " "
                    + f(height - y2) + " l S Q");
        }

        /** y is the text baseline. */
        public void text(float x, float y, String s, float size, boolean bold, Color color) {
            if (s == null || s.isEmpty()) return;
            ops("BT /" + (bold ? "F2" : "F1") + " " + f(size) + " Tf " + color.op("rg") + " " + f(x) + " " + f(height - y) + " Td");
            content.write('(');
            for (byte b : encode(s)) {
                int c = b & 0xff;
                if (c == '(' || c == ')' || c == '\\') content.write('\\');
                content.write(c);
            }
            ops(") Tj ET");
        }

        public void textRight(float xRight, float y, String s, float size, boolean bold, Color color) {
            text(xRight - PdfDocument.width(s, size, bold), y, s, size, bold, color);
        }

        public void textCenter(float xCenter, float y, String s, float size, boolean bold, Color color) {
            text(xCenter - PdfDocument.width(s, size, bold) / 2, y, s, size, bold, color);
        }
    }

    private final List<Page> pages = new ArrayList<>();
    private final String title;
    private final String author;

    public PdfDocument(String title, String author) {
        this.title = title;
        this.author = author;
    }

    public Page addPage(float width, float height) {
        Page p = new Page(width, height);
        pages.add(p);
        return p;
    }

    public List<Page> pages() {
        return pages;
    }

    // ---- text metrics (Adobe AFM widths for characters 32..126, in 1/1000 em) --------------------------------------

    private static final short[] HELV = {278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
            556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, 1015, 667, 667, 722, 722, 667,
            611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278,
            278, 278, 469, 556, 333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556,
            333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};
    private static final short[] HELV_BOLD = {278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278,
            278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611, 975, 722, 722, 722, 722,
            667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611,
            333, 278, 333, 584, 556, 333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611, 611,
            611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584};

    public static float width(String s, float size, boolean bold) {
        short[] w = bold ? HELV_BOLD : HELV;
        float total = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 126) {
                String base = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
                c = base.isEmpty() ? '?' : base.charAt(0);
            }
            total += c >= 32 && c <= 126 ? w[c - 32] : c == '€' ? 556 : 556;
        }
        return total * size / 1000f;
    }

    /** Shortens s with "…" so that it fits into maxWidth. */
    public static String fit(String s, float maxWidth, float size, boolean bold) {
        if (s == null || width(s, size, bold) <= maxWidth) return s;
        String t = s;
        while (!t.isEmpty() && width(t + "…", size, bold) > maxWidth) t = t.substring(0, t.length() - 1);
        return t.stripTrailing() + "…";
    }

    /** WinAnsi (cp1252): Latin-1 maps 1:1, plus a few typographic characters; others become '?'. */
    static byte[] encode(String s) {
        byte[] out = new byte[s.length()];
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int b = switch (c) {
                case '€' -> 0x80;
                case '…' -> 0x85;
                case '•' -> 0x95;
                case '–' -> 0x96;
                case '—' -> 0x97;
                case '‘' -> 0x91;
                case '’' -> 0x92;
                case '“' -> 0x93;
                case '”' -> 0x94;
                default -> c >= 32 && c <= 126 || c >= 0xA0 && c <= 0xFF ? c : '?';
            };
            out[n++] = (byte) b;
        }
        return out;
    }

    private static String f(float v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.endsWith(".00") ? s.substring(0, s.length() - 3) : s;
    }

    private static String pdfString(String s) {
        // info strings as UTF-16BE hex so any character works
        StringBuilder sb = new StringBuilder("<FEFF");
        for (char c : s.toCharArray()) sb.append(String.format("%04X", (int) c));
        return sb.append('>').toString();
    }

    // ---- serialisation ---------------------------------------------------------------------------------------------

    public byte[] toBytes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();
        int pageCount = pages.size();
        // objects: 1 catalog, 2 pages, 3 F1, 4 F2, 5 info, then (page, content) pairs
        write(out, "%PDF-1.4\n%âãÏÓ\n");

        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pageCount; i++) kids.append(6 + i * 2).append(" 0 R ");

        obj(out, offsets, 1, "<< /Type /Catalog /Pages 2 0 R >>");
        obj(out, offsets, 2, "<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count " + pageCount + " >>");
        obj(out, offsets, 3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        obj(out, offsets, 4, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");
        String now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        obj(out, offsets, 5, "<< /Title " + pdfString(title) + " /Author " + pdfString(author)
                + " /Producer (MomentumDesk) /CreationDate (D:" + now + ") >>");

        for (int i = 0; i < pageCount; i++) {
            Page p = pages.get(i);
            int pageObj = 6 + i * 2, contentObj = pageObj + 1;
            obj(out, offsets, pageObj, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + f(p.width) + " " + f(p.height)
                    + "] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents " + contentObj + " 0 R >>");
            byte[] data = deflate(p.content.toByteArray());
            offsets.add(out.size());
            write(out, contentObj + " 0 obj\n<< /Length " + data.length + " /Filter /FlateDecode >>\nstream\n");
            out.writeBytes(data);
            write(out, "\nendstream\nendobj\n");
        }

        int xref = out.size();
        int count = 5 + pageCount * 2;
        StringBuilder sb = new StringBuilder("xref\n0 " + (count + 1) + "\n0000000000 65535 f \n");
        for (int off : offsets) sb.append(String.format("%010d 00000 n \n", off));
        sb.append("trailer\n<< /Size ").append(count + 1).append(" /Root 1 0 R /Info 5 0 R >>\nstartxref\n")
                .append(xref).append("\n%%EOF\n");
        write(out, sb.toString());
        return out.toByteArray();
    }

    private static void obj(ByteArrayOutputStream out, List<Integer> offsets, int num, String body) {
        offsets.add(out.size());
        write(out, num + " 0 obj\n" + body + "\nendobj\n");
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static byte[] deflate(byte[] in) {
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        d.setInput(in);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length / 3 + 64);
        byte[] buf = new byte[8192];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return out.toByteArray();
    }
}
