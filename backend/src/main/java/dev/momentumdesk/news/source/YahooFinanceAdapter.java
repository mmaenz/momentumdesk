package dev.momentumdesk.news.source;

import dev.momentumdesk.news.FeedParser;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Yahoo Finance headline feed per symbol, for the current scanner leaders. Yahoo mixes in general market stories,
 * so an item is only tagged when its text actually mentions the symbol.
 */
@Singleton
public class YahooFinanceAdapter implements NewsAdapter {
    static final int SYMBOLS = 10;

    @Override
    public String id() {
        return "yahoo-finance";
    }

    @Override
    public String name() {
        return "Yahoo Finance (scanner symbols)";
    }

    @Override
    public String description() {
        return "Headlines for the top " + SYMBOLS + " scanner symbols; only items that mention the symbol are tagged.";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(120);
    }

    @Override
    public List<Draft> fetch(AdapterContext ctx) throws Exception {
        List<Draft> out = new ArrayList<>();
        Exception first = null;
        int ok = 0;
        for (String sym : ctx.scannerSymbols().stream().limit(SYMBOLS).toList()) {
            try {
                byte[] xml = ctx.http().feed("https://feeds.finance.yahoo.com/rss/2.0/headline?s=" + sym + "&region=US&lang=en-US");
                ok++;
                for (FeedParser.Entry e : FeedParser.parse(xml)) {
                    if (e.link() == null || e.title() == null) continue;
                    String title = FeedParser.decodeEntities(e.title()).strip();
                    String summary = FeedParser.stripHtml(e.summary());
                    if (!mentions(title + " " + (summary == null ? "" : summary), sym)) continue;
                    out.add(new Draft(title, e.link().strip(), summary, null, List.of(sym),
                            e.published() == null ? Instant.now() : e.published(), Kind.NEWS));
                }
            } catch (Exception ex) {
                if (first == null) first = ex;
            }
        }
        if (ok == 0 && first != null) throw first;
        return out;
    }

    /** Whole-word, case-sensitive ticker match (or $TICKER), so "AI" does not match "said". */
    static boolean mentions(String text, String symbol) {
        return Pattern.compile("(?<![A-Za-z0-9])\\$?" + Pattern.quote(symbol.toUpperCase(Locale.ROOT)) + "(?![A-Za-z0-9])")
                .matcher(text).find();
    }
}
