package dev.momentumdesk.news;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds exchange-qualified tickers in press release text, e.g. "(NASDAQ: ABCD)", "(Nasdaq CM: XY)",
 * "NYSE American: ZZZ", "(OTCQB: ABCD)".
 */
public final class TickerExtractor {
    private static final Pattern EXCHANGE_TICKER = Pattern.compile(
            "(?i:\\b(?:NASDAQ(?:\\s*(?:CM|GM|GS|Capital Market|Global Market|Global Select Market))?"
                    + "|NYSE(?:\\s*(?:American|MKT|Arca))?|AMEX|OTCQB|OTCQX|OTC Pink|OTC|Cboe(?:\\s*BZX)?))"
                    + "\\s*:\\s*\\$?([A-Z]{1,5}(?:\\.[A-Z])?)\\b");
    private static final Pattern EDGAR_TITLE = Pattern.compile("\\((\\d{4,10})\\)\\s*\\((?:Filer|Subject)\\)");

    private TickerExtractor() {}

    public static List<String> extract(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return List.of();
        Matcher m = EXCHANGE_TICKER.matcher(text);
        while (m.find()) out.add(m.group(1).toUpperCase());
        return List.copyOf(out);
    }

    /** EDGAR feed titles look like "8-K - Acme Corp (0001234567) (Filer)". */
    public static Long edgarCik(String title) {
        if (title == null) return null;
        Matcher m = EDGAR_TITLE.matcher(title);
        return m.find() ? Long.valueOf(m.group(1)) : null;
    }
}
