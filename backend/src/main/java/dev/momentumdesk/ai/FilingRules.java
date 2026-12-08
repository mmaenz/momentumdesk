package dev.momentumdesk.ai;

import dev.momentumdesk.news.NewsItem;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SEC 8-K filings are rated by the Items they report (EDGAR lists them in the item's summary, "Item 3.02: …"); the
 * filing text itself is not read. Which 8-Ks the sweep rates at all is {@code NewsRepository.AUTO_RATED}
 * ({@link #RATED_ITEMS}). Two Items need no AI: their meaning for the stock is fixed, and every AI rating of them so far
 * was negative: 3.01 (delisting notice / listing rule not met) and 3.02 (unregistered sale of shares = dilution).
 */
public final class FilingRules {
    /**
     * 8-K Items worth rating, as a PostgreSQL regex on the summary: agreements and bankruptcy (1.01-1.03), acquisitions,
     * results, debt, impairments (2.01-2.06), delisting, dilution, holders' rights (3.01-3.03), restatement (4.02),
     * change in control (5.01). Not: officer changes, votes, bylaws, Reg FD, other events, exhibits only.
     */
    public static final String RATED_ITEMS = "Item (1\\.0[1-3]|2\\.0[1-6]|3\\.0[1-3]|4\\.02|5\\.01)";

    public static final String PROVIDER = "RULE";

    private static final Pattern ITEM = Pattern.compile("Item (\\d\\.\\d{2})");

    /** A rating decided by rule: score, catalyst, summary, and the Item(s) it is based on (shown as the "model"). */
    public record Fixed(int score, String catalyst, String summary, String model) {}

    private FilingRules() {}

    static boolean is8K(NewsItem n) {
        return "FILING".equals(n.kind()) && n.title() != null && n.title().startsWith("8-K - ");
    }

    static Set<String> items(String summary) {
        Set<String> out = new LinkedHashSet<>();
        if (summary == null) return out;
        Matcher m = ITEM.matcher(summary);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** The fixed rating of an 8-K reporting Item 3.01 and/or 3.02; empty for everything else (rated by AI). */
    public static Optional<Fixed> fixed(NewsItem n) {
        if (!is8K(n)) return Optional.empty();
        Set<String> items = items(n.summary());
        boolean delisting = items.contains("3.01"), dilution = items.contains("3.02");
        if (!delisting && !dilution) return Optional.empty();
        String company = n.title().substring("8-K - ".length()).replaceAll("\\s*\\(\\d{6,}\\).*$", "").strip();
        String what = delisting && dilution
                ? "notice of delisting or failure to meet a listing rule (Item 3.01) and an unregistered sale of shares, i.e. dilution (Item 3.02)"
                : delisting ? "notice of delisting or failure to meet a listing rule (Item 3.01)"
                : "unregistered sale of shares, i.e. dilution (Item 3.02)";
        String summary = company + " reports " + what + " in an 8-K.";
        if (summary.length() > RatingPrompt.MAX_SUMMARY) summary = summary.substring(0, RatingPrompt.MAX_SUMMARY - 1) + "…";
        return Optional.of(new Fixed(2, delisting ? "DELISTING" : "OFFERING_DILUTION", summary,
                "SEC 8-K Item " + (delisting && dilution ? "3.01 + 3.02" : delisting ? "3.01" : "3.02")));
    }
}
