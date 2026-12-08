package dev.momentumdesk.news.source;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/** Shared by the Nasdaq and NYSE halt adapters: one URL per halt so both sources deduplicate. */
final class Halts {
    static final ZoneId NY = ZoneId.of("America/New_York");
    private static final Map<String, String> REASONS = Map.ofEntries(
            Map.entry("T1", "news pending"), Map.entry("T2", "news released"), Map.entry("T3", "news and resumption times"),
            Map.entry("T5", "single stock trading pause"), Map.entry("T6", "extraordinary market activity"),
            Map.entry("T8", "ETF halt"), Map.entry("T12", "additional information requested"),
            Map.entry("H4", "non-compliance"), Map.entry("H9", "not current in filings"), Map.entry("H10", "SEC trading suspension"),
            Map.entry("H11", "regulatory concern"), Map.entry("LUDP", "volatility trading pause (LULD)"),
            Map.entry("LUDS", "volatility trading pause, straddle"), Map.entry("MWC1", "market-wide circuit breaker level 1"),
            Map.entry("M", "volatility trading pause"), Map.entry("IPO1", "IPO not yet trading"), Map.entry("D", "security deletion"));

    private Halts() {}

    static String reason(String code) {
        if (code == null || code.isBlank()) return "halt";
        String r = REASONS.get(code.strip().toUpperCase());
        return r == null ? code.strip() : r + " (" + code.strip() + ")";
    }

    static String url(String symbol, LocalDate date, LocalTime time) {
        return "https://www.nasdaqtrader.com/trader.aspx?id=TradeHalts#" + symbol + "-"
                + date.format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + time.withNano(0).format(DateTimeFormatter.ofPattern("HHmmss"));
    }

    static String title(String symbol, String name, String reason) {
        return "Trading halt: " + symbol + (name == null || name.isBlank() ? "" : " (" + name.strip() + ")") + " – " + reason;
    }
}
