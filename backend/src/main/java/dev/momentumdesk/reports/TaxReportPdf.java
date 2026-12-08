package dev.momentumdesk.reports;

import dev.momentumdesk.reports.PdfDocument.Color;
import dev.momentumdesk.reports.PdfDocument.Page;
import dev.momentumdesk.reports.TaxReport.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Renders a {@link TaxReport} as an A4 landscape PDF: summary page, trade list, results by symbol. */
public final class TaxReportPdf {
    private static final float W = PdfDocument.A4_LONG, H = PdfDocument.A4_SHORT, M = 32, CONTENT_W = W - 2 * M;

    private static final Color INK = Color.hex(0x0f172a), TEXT = Color.hex(0x1e293b), MUTED = Color.hex(0x64748b),
            LINE = Color.hex(0xe2e8f0), STRIPE = Color.hex(0xf8fafc), CARD = Color.hex(0xf1f5f9),
            GREEN = Color.hex(0x15803d), RED = Color.hex(0xb91c1c), ACCENT = Color.hex(0x2563eb),
            WHITE = new Color(255, 255, 255), BAND_SUB = Color.hex(0x94a3b8), HEAD = Color.hex(0x1e293b),
            GREEN_BAR = Color.hex(0x22c55e), RED_BAR = Color.hex(0xef4444);
    private static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private TaxReportPdf() {}

    enum Align { LEFT, RIGHT }

    record Column(String title, float width, Align align) {}

    record Cell(String text, Color color, boolean bold) {
        static Cell of(String t) {
            return new Cell(t, TEXT, false);
        }

        static Cell pnl(BigDecimal v) {
            return new Cell(signed(v), v.signum() > 0 ? GREEN : v.signum() < 0 ? RED : TEXT, true);
        }
    }

    public static byte[] render(TaxReport r) {
        PdfDocument doc = new PdfDocument("Trading tax report " + r.year(), r.owner());
        summaryPage(doc, r);
        tradePages(doc, r);
        symbolPages(doc, r);
        footers(doc, r);
        return doc.toBytes();
    }

    // ---- page 1 --------------------------------------------------------------------------------------------------

    private static void summaryPage(PdfDocument doc, TaxReport r) {
        Page p = doc.addPage(W, H);
        Summary s = r.summary();
        String cur = r.currency();

        p.rect(0, 0, W, 78, INK);
        p.rect(0, 78, W, 3, ACCENT);
        p.text(M, 38, "Trading Tax Report " + r.year(), 22, true, WHITE);
        p.text(M, 59, "Realized gains and losses  •  " + r.owner(), 10, false, BAND_SUB);
        p.textRight(W - M, 38, "All amounts in " + cur, 11, true, WHITE);
        p.textRight(W - M, 59, "Times: " + r.timezone() + "  •  Generated "
                + r.generatedAt().atZone(ZoneId.of(r.timezone())).format(DT), 9, false, BAND_SUB);

        // KPI cards
        float gap = 10, cw = (CONTENT_W - 4 * gap) / 5, y = 100, ch = 66;
        Object[][] cards = {
                {"NET RESULT", signed(s.net()) + " " + cur, color(s.net()), "after fees, " + s.trades() + " closed trades"},
                {"GAINS", money(s.gains()), GREEN, s.wins() + " winning trades"},
                {"LOSSES", money(s.lossesTotal()), RED, s.losses() + " losing trades"},
                {"WIN RATE", s.winRate() == null ? "—" : s.winRate().toPlainString() + " %", TEXT,
                        s.wins() + " won / " + s.losses() + " lost / " + s.breakeven() + " even"},
                {"FEES", money(s.fees()), TEXT, "commissions and fees"}};
        for (int i = 0; i < cards.length; i++) {
            float x = M + i * (cw + gap);
            p.rect(x, y, cw, ch, CARD);
            p.rect(x, y, 3, ch, (Color) cards[i][2] == TEXT ? ACCENT : (Color) cards[i][2]);
            p.text(x + 12, y + 18, (String) cards[i][0], 7.5f, true, MUTED);
            p.text(x + 12, y + 42, PdfDocument.fit((String) cards[i][1], cw - 20, 16, true), 16, true, (Color) cards[i][2]);
            p.text(x + 12, y + 57, PdfDocument.fit((String) cards[i][3], cw - 20, 7.5f, false), 7.5f, false, MUTED);
        }

        // overview (left)
        float top = 192, lx = M, lw = 300;
        sectionTitle(p, lx, top, lw, "Overview");
        Object[][] rows = {
                {"Proceeds", money(s.proceeds()), false},
                {"Cost basis", money(s.cost()), false},
                {"Fees", money(s.fees()), false},
                {"Net result", signed(s.net()), true},
                null,
                {"Short-term (held 1 year or less)", signed(s.shortTermNet()), false},
                {"Long-term (held more than 1 year)", signed(s.longTermNet()), false},
                {"Largest win", s.largestWin() == null ? "—" : signed(s.largestWin()), false},
                {"Largest loss", s.largestLoss() == null ? "—" : signed(s.largestLoss()), false},
                {"Open trades (not included)", String.valueOf(r.openTrades()), false}};
        float ry = top + 26;
        for (Object[] row : rows) {
            if (row == null) {
                ry += 6;
                continue;
            }
            boolean bold = (Boolean) row[2];
            if (bold) p.line(lx, ry - 11, lx + lw, ry - 11, 0.8f, MUTED);
            p.text(lx, ry, (String) row[0], 9, bold, bold ? INK : TEXT);
            Color c = bold ? color(s.net()) : TEXT;
            boolean amount = !((String) row[0]).startsWith("Open trades") && !"—".equals(row[1]);
            p.textRight(lx + lw, ry, (String) row[1] + (amount ? " " + cur : ""), 9, bold, c);
            ry += bold ? 20 : 17;
            if (!bold) p.line(lx, ry - 12, lx + lw, ry - 12, 0.3f, LINE);
        }

        // monthly chart (right)
        float cx = M + 340, cwid = W - M - cx;
        sectionTitle(p, cx, top, cwid, "Result by month (" + cur + ")");
        chart(p, r.months(), cx, top + 22, cwid, 158);

        // monthly table
        float ty = 404;
        sectionTitle(p, M, ty, CONTENT_W, "Monthly breakdown");
        float labelW = 72, colW = (CONTENT_W - labelW) / 13;
        float hy = ty + 10;
        p.rect(M, hy, CONTENT_W, 16, HEAD);
        for (int m = 0; m < 12; m++) p.textRight(M + labelW + (m + 1) * colW - 4, hy + 11, MONTHS[m], 7.5f, true, WHITE);
        p.textRight(M + labelW + 13 * colW - 4, hy + 11, "Total", 7.5f, true, WHITE);
        String[] labels = {"Trades", "Gains", "Losses", "Net"};
        for (int row = 0; row < 4; row++) {
            float yy = hy + 16 + row * 15;
            if (row % 2 == 1) p.rect(M, yy, CONTENT_W, 15, STRIPE);
            p.text(M + 4, yy + 10.5f, labels[row], 7.5f, true, TEXT);
            for (int m = 0; m <= 12; m++) {
                BigDecimal v;
                String t;
                if (m < 12) {
                    Period pm = r.months().get(m);
                    v = switch (row) { case 0 -> BigDecimal.valueOf(pm.trades()); case 1 -> pm.gains(); case 2 -> pm.losses(); default -> pm.net(); };
                } else {
                    v = switch (row) { case 0 -> BigDecimal.valueOf(s.trades()); case 1 -> s.gains(); case 2 -> s.lossesTotal(); default -> s.net(); };
                }
                t = row == 0 ? v.toPlainString() : v.signum() == 0 ? "–" : row == 3 ? signed(v) : money(v);
                Color c = row == 3 ? color(v) : row == 1 && v.signum() != 0 ? GREEN : row == 2 && v.signum() != 0 ? RED : TEXT;
                p.textRight(M + labelW + (m + 1) * colW - 4, yy + 10.5f, PdfDocument.fit(t, colW - 6, 7.5f, row == 3 || m == 12),
                        7.5f, row == 3 || m == 12, c);
            }
        }
        p.line(M, hy + 16 + 60, M + CONTENT_W, hy + 16 + 60, 0.5f, LINE);

        // notes
        List<String> notes = new ArrayList<>();
        notes.add("Trades are assigned to the year in which they were closed. Profit/loss = proceeds - cost basis - fees. "
                + "Source: trades recorded in MomentumDesk (journal entries and broker imports); open positions are not included.");
        if (r.fxNote() != null) notes.add(r.fxNote());
        if (r.paperIncluded() && r.paperTrades() > 0) {
            notes.add("Includes " + r.paperTrades() + " paper (simulated) trade(s), marked \"(paper)\" in the source column: they are not taxable.");
        } else if (r.paperTrades() > 0) {
            notes.add(r.paperTrades() + " paper (simulated) trade(s) closed in " + r.year() + " are not included.");
        }
        notes.add("This report is a summary for your records and not tax advice. Compare it with your broker's official "
                + "annual tax documents (e.g. Form 1099-B, Jahressteuerbescheinigung). Wash-sale rules and loss carry-forwards are not applied.");
        float ny = 512;
        for (String n : notes) {
            for (String line : wrap(n, CONTENT_W, 7.5f)) {
                p.text(M, ny, line, 7.5f, false, MUTED);
                ny += 10;
            }
            ny += 2;
        }
    }

    private static void chart(Page p, List<Period> months, float x, float y, float w, float h) {
        BigDecimal maxPos = BigDecimal.ZERO, maxNeg = BigDecimal.ZERO;
        for (Period m : months) {
            if (m.net().compareTo(maxPos) > 0) maxPos = m.net();
            if (m.net().compareTo(maxNeg) < 0) maxNeg = m.net();
        }
        double pos = maxPos.doubleValue(), neg = -maxNeg.doubleValue(), range = pos + neg;
        float plotTop = y + 12, plotH = h - 30;
        float zeroY = range == 0 ? plotTop + plotH / 2 : (float) (plotTop + plotH * pos / range);
        float slot = w / 12, bw = slot * 0.58f;
        for (int i = 0; i < 12; i++) {
            Period m = months.get(i);
            float cx = x + slot * i + slot / 2;
            if (i % 2 == 0) p.rect(x + slot * i, plotTop - 10, slot, plotH + 20, STRIPE);
            double v = m.net().doubleValue();
            if (range > 0 && v != 0) {
                float bh = Math.max(1, (float) (plotH * Math.abs(v) / range));
                if (v > 0) p.rect(cx - bw / 2, zeroY - bh, bw, bh, GREEN_BAR);
                else p.rect(cx - bw / 2, zeroY, bw, bh, RED_BAR);
                String label = compact(m.net());
                float ly = v > 0 ? zeroY - bh - 3 : zeroY + bh + 8;
                p.textCenter(cx, ly, label, 6.5f, true, v > 0 ? GREEN : RED);
            }
            p.textCenter(cx, plotTop + plotH + 20, MONTHS[i], 7.5f, false, MUTED);
        }
        p.line(x, zeroY, x + w, zeroY, 0.8f, MUTED);
        if (range == 0) p.textCenter(x + w / 2, zeroY - 8, "No closed trades", 8, false, MUTED);
    }

    // ---- trade list ----------------------------------------------------------------------------------------------

    private static void tradePages(PdfDocument doc, TaxReport r) {
        String c = r.currency();
        List<Column> cols = List.of(
                new Column("#", 24, Align.RIGHT), new Column("Symbol", 44, Align.LEFT),
                new Column("Company", 122, Align.LEFT), new Column("Side", 40, Align.LEFT),
                new Column("Qty", 40, Align.RIGHT), new Column("Opened", 74, Align.LEFT),
                new Column("Closed", 74, Align.LEFT), new Column("Entry USD", 50, Align.RIGHT),
                new Column("Exit USD", 50, Align.RIGHT), new Column("Cost " + c, 64, Align.RIGHT),
                new Column("Proceeds " + c, 64, Align.RIGHT), new Column("Fees " + c, 42, Align.RIGHT),
                new Column("P&L " + c, 64, Align.RIGHT), new Column("Days", 26, Align.RIGHT));
        List<List<Cell>> rows = new ArrayList<>();
        for (Trade t : r.trades()) {
            rows.add(List.of(Cell.of(String.valueOf(t.no())), new Cell(t.symbol(), INK, true), Cell.of(t.company()),
                    Cell.of(t.side()), Cell.of(String.format(Locale.US, "%,d", t.qty())), Cell.of(t.opened().format(DT)),
                    Cell.of(t.closed().format(DT)), Cell.of(price(t.entryPrice())), Cell.of(price(t.exitPrice())),
                    Cell.of(money(t.cost())), Cell.of(money(t.proceeds())), Cell.of(money(t.fees())), Cell.pnl(t.pnl()),
                    Cell.of(String.valueOf(t.holdingDays()))));
        }
        Summary s = r.summary();
        List<Cell> total = new ArrayList<>();
        for (int i = 0; i < cols.size(); i++) total.add(Cell.of(""));
        total.set(1, new Cell("Total", INK, true));
        total.set(2, new Cell(s.trades() + " trades", MUTED, false));
        total.set(9, new Cell(money(s.cost()), INK, true));
        total.set(10, new Cell(money(s.proceeds()), INK, true));
        total.set(11, new Cell(money(s.fees()), INK, true));
        total.set(12, Cell.pnl(s.net()));
        table(doc, r, "Trades " + r.year(), "Every closed trade, in order of closing time (" + r.timezone() + ")",
                cols, rows, total, "No closed trades in " + r.year() + ".");
    }

    private static void symbolPages(PdfDocument doc, TaxReport r) {
        if (r.symbols().isEmpty()) return;
        String c = r.currency();
        List<Column> cols = List.of(new Column("Symbol", 70, Align.LEFT), new Column("Company", 318, Align.LEFT),
                new Column("Trades", 70, Align.RIGHT), new Column("Gains " + c, 105, Align.RIGHT),
                new Column("Losses " + c, 105, Align.RIGHT), new Column("Net " + c, 110, Align.RIGHT));
        List<List<Cell>> rows = new ArrayList<>();
        for (SymbolTotal t : r.symbols()) {
            rows.add(List.of(new Cell(t.symbol(), INK, true), Cell.of(t.company()), Cell.of(String.valueOf(t.trades())),
                    new Cell(money(t.gains()), t.gains().signum() == 0 ? TEXT : GREEN, false),
                    new Cell(money(t.losses()), t.losses().signum() == 0 ? TEXT : RED, false), Cell.pnl(t.net())));
        }
        Summary s = r.summary();
        List<Cell> total = List.of(new Cell("Total", INK, true), new Cell(r.symbols().size() + " symbols", MUTED, false),
                new Cell(String.valueOf(s.trades()), INK, true), new Cell(money(s.gains()), GREEN, true),
                new Cell(money(s.lossesTotal()), RED, true), Cell.pnl(s.net()));
        table(doc, r, "Results by symbol " + r.year(), "Sorted by net result", cols, rows, total, null);
    }

    /** Paginated table with a repeated header; the total row goes after the last row. */
    private static void table(PdfDocument doc, TaxReport r, String title, String subtitle, List<Column> cols,
                              List<List<Cell>> rows, List<Cell> total, String emptyText) {
        float tableW = (float) cols.stream().mapToDouble(Column::width).sum();
        float rowH = 14.5f, headY = 74, bottom = H - 44;
        int i = 0;
        do {
            Page p = doc.addPage(W, H);
            p.rect(0, 0, W, 48, INK);
            p.rect(0, 48, W, 2, ACCENT);
            p.text(M, 30, title, 15, true, WHITE);
            p.textRight(W - M, 30, subtitle, 8.5f, false, BAND_SUB);
            p.rect(M, headY, tableW, 18, HEAD);
            float x = M;
            for (Column c : cols) {
                if (c.align() == Align.RIGHT) p.textRight(x + c.width() - 4, headY + 12, c.title(), 7.5f, true, WHITE);
                else p.text(x + 4, headY + 12, c.title(), 7.5f, true, WHITE);
                x += c.width();
            }
            float y = headY + 18;
            if (rows.isEmpty() && emptyText != null) {
                p.text(M + 4, y + 20, emptyText, 9, false, MUTED);
                return;
            }
            int onPage = 0;
            while (i < rows.size() && y + rowH <= bottom - (i == rows.size() - 1 ? 20 : 0)) {
                if (onPage % 2 == 1) p.rect(M, y, tableW, rowH, STRIPE);
                drawRow(p, cols, rows.get(i), y, rowH);
                y += rowH;
                i++;
                onPage++;
            }
            p.line(M, y, M + tableW, y, 0.4f, LINE);
            if (i >= rows.size() && total != null) {
                p.line(M, y + 1, M + tableW, y + 1, 1f, INK);
                drawRow(p, cols, total, y + 3, 16);
            }
        } while (i < rows.size());
    }

    private static void drawRow(Page p, List<Column> cols, List<Cell> cells, float y, float h) {
        float x = M;
        for (int c = 0; c < cols.size(); c++) {
            Column col = cols.get(c);
            Cell cell = cells.get(c);
            String t = PdfDocument.fit(cell.text(), col.width() - 8, 7.5f, cell.bold());
            float base = y + h / 2 + 2.7f;
            if (col.align() == Align.RIGHT) p.textRight(x + col.width() - 4, base, t, 7.5f, cell.bold(), cell.color());
            else p.text(x + 4, base, t, 7.5f, cell.bold(), cell.color());
            x += col.width();
        }
    }

    private static void sectionTitle(Page p, float x, float y, float w, String title) {
        p.text(x, y, title, 11, true, INK);
        p.line(x, y + 6, x + w, y + 6, 0.8f, LINE);
    }

    private static void footers(PdfDocument doc, TaxReport r) {
        int n = doc.pages().size();
        for (int i = 0; i < n; i++) {
            Page p = doc.pages().get(i);
            p.line(M, H - 30, W - M, H - 30, 0.4f, LINE);
            p.text(M, H - 18, "MomentumDesk  •  Tax report " + r.year() + "  •  " + r.owner(), 7.5f, false, MUTED);
            p.textRight(W - M, H - 18, "Page " + (i + 1) + " of " + n, 7.5f, false, MUTED);
        }
    }

    // ---- formatting ----------------------------------------------------------------------------------------------

    private static DecimalFormat fmt(String pattern) {
        return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US));
    }

    static String money(BigDecimal v) {
        return v == null ? "—" : fmt("#,##0.00").format(v.setScale(2, RoundingMode.HALF_UP));
    }

    static String signed(BigDecimal v) {
        if (v == null) return "—";
        return (v.signum() > 0 ? "+" : "") + money(v);
    }

    /** Entry / exit prices: at least 2, at most 4 decimals. */
    static String price(BigDecimal v) {
        return v == null ? "—" : fmt("#,##0.00##").format(v);
    }

    /** Short chart labels: 950, 1.2k, 34k, 1.5M */
    static String compact(BigDecimal v) {
        double a = Math.abs(v.doubleValue());
        String s = a >= 1_000_000 ? fmt("0.#").format(a / 1_000_000) + "M"
                : a >= 10_000 ? fmt("0").format(a / 1000) + "k"
                : a >= 1000 ? fmt("0.#").format(a / 1000) + "k" : fmt("0").format(a);
        return (v.signum() < 0 ? "-" : "+") + s;
    }

    private static Color color(BigDecimal v) {
        return v == null || v.signum() == 0 ? TEXT : v.signum() > 0 ? GREEN : RED;
    }

    static List<String> wrap(String text, float width, float size) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (PdfDocument.width(candidate, size, false) > width && !line.isEmpty()) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }
}
