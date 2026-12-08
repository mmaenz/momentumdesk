package dev.momentumdesk.reports;

import dev.momentumdesk.reports.TaxReport.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** RFC 4180-style CSV with ";" as separator; decimal comma for EUR files, point otherwise; ISO dates, UTF-8, CRLF line ends, no BOM. */
public final class CsvExport {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private CsvExport() {}

    public static byte[] trades(TaxReport r) {
        StringBuilder sb = new StringBuilder();
        char dec = decimalMark(r.currency());
        row(sb, "trade_no", "symbol", "company", "side", "quantity", "open_date", "open_time", "close_date", "close_time",
                "timezone", "entry_price_usd", "exit_price_usd", "currency", "cost_basis", "proceeds", "fees",
                "profit_loss", "result", "holding_days", "term", "usd_per_eur_open", "usd_per_eur_close", "source");
        for (Trade t : r.trades()) {
            row(sb, String.valueOf(t.no()), t.symbol(), t.company(), t.side(), String.valueOf(t.qty()),
                    t.opened().format(DATE), t.opened().format(TIME), t.closed().format(DATE), t.closed().format(TIME),
                    r.timezone(), num(dec, t.entryPrice()), num(dec, t.exitPrice()), r.currency(), num(dec, t.cost()), num(dec, t.proceeds()),
                    num(dec, t.fees()), num(dec, t.pnl()), result(t.pnl()), String.valueOf(t.holdingDays()), t.term(),
                    num(dec, t.fxOpen()), num(dec, t.fxClose()), t.source());
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** One table for every figure: section,label,trades,gains,losses,net (+ currency). */
    public static byte[] summary(TaxReport r) {
        StringBuilder sb = new StringBuilder();
        char dec = decimalMark(r.currency());
        String c = r.currency();
        row(sb, "section", "label", "trades", "gains", "losses", "net", "currency");
        Summary s = r.summary();
        row(sb, "total", String.valueOf(r.year()), String.valueOf(s.trades()), num(dec, s.gains()), num(dec, s.lossesTotal()), num(dec, s.net()), c);
        row(sb, "total", "proceeds", "", "", "", num(dec, s.proceeds()), c);
        row(sb, "total", "cost_basis", "", "", "", num(dec, s.cost()), c);
        row(sb, "total", "fees", "", "", "", num(dec, s.fees()), c);
        row(sb, "term", "short_term", "", "", "", num(dec, s.shortTermNet()), c);
        row(sb, "term", "long_term", "", "", "", num(dec, s.longTermNet()), c);
        row(sb, "stats", "wins", String.valueOf(s.wins()), "", "", "", "");
        row(sb, "stats", "losses", String.valueOf(s.losses()), "", "", "", "");
        row(sb, "stats", "breakeven", String.valueOf(s.breakeven()), "", "", "", "");
        row(sb, "stats", "win_rate_pct", "", "", "", num(dec, s.winRate()), "");
        row(sb, "stats", "open_trades_not_included", String.valueOf(r.openTrades()), "", "", "", "");
        row(sb, "stats", r.paperIncluded() ? "paper_trades_included" : "paper_trades_not_included",
                String.valueOf(r.paperTrades()), "", "", "", "");
        for (Period p : r.months()) {
            row(sb, "month", String.format("%d-%02d", r.year(), p.month()), String.valueOf(p.trades()), num(dec, p.gains()),
                    num(dec, p.losses()), num(dec, p.net()), c);
        }
        for (SymbolTotal t : r.symbols()) {
            row(sb, "symbol", t.symbol(), String.valueOf(t.trades()), num(dec, t.gains()), num(dec, t.losses()), num(dec, t.net()), c);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String result(BigDecimal pnl) {
        int s = pnl.signum();
        return s > 0 ? "WIN" : s < 0 ? "LOSS" : "BREAKEVEN";
    }

    /** Euro files use the decimal comma (12,50, as German/European spreadsheets expect); USD and others the point. */
    static char decimalMark(String currency) {
        return "EUR".equals(currency) ? ',' : '.';
    }

    static String num(BigDecimal v) {
        return num('.', v);
    }

    static String num(char decimalMark, BigDecimal v) {
        if (v == null) return "";
        String plain = v.stripTrailingZeros().scale() < 0 ? v.setScale(0).toPlainString() : v.stripTrailingZeros().toPlainString();
        return decimalMark == '.' ? plain : plain.replace('.', decimalMark);
    }

    static void row(StringBuilder sb, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) sb.append(';');
            sb.append(escape(cells[i]));
        }
        sb.append("\r\n");
    }

    static String escape(String v) {
        if (v == null) return "";
        String s = v;
        // neutralise spreadsheet formulas (CSV injection) in text cells
        if (!s.isEmpty() && "=+@".indexOf(s.charAt(0)) >= 0 || s.startsWith("-") && !s.matches("-?[0-9.,]+")) s = "'" + s;
        if (s.contains(";") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }

}
