package dev.momentumdesk.news;

import io.micronaut.core.annotation.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Recognises the same press release published by several sources. Aggregators (StockTitan, Benzinga, Yahoo) repeat the
 * wire services' headlines with other capitalisation, quote characters or a cut-off end, under another URL.
 */
public final class Duplicates {
    /** copies of one release appear within hours; quarterly look-alikes ("… announces quarterly dividend") are months apart */
    public static final Duration WINDOW = Duration.ofDays(3);
    /** shorter headlines are too generic to identify a release */
    public static final int MIN_KEY = 20;
    /** a cut-off headline matches its full version if at least this much of it is left */
    public static final int MIN_PREFIX = 50;
    public static final int MAX_KEY = 200;
    /**
     * Sources often tag different tickers for one story (OTC vs. home listing, or a wrong match): a distinctive
     * headline from another source within this time is the same story even when the tickers disagree.
     */
    public static final Duration CROSS_SOURCE_WINDOW = Duration.ofHours(24);
    public static final int MIN_CROSS_SOURCE_KEY = 30;

    private Duplicates() {}

    /** Press releases and news are compared; halts have their own key and SEC filings often share titles. */
    public static boolean applies(String kind) {
        return "PRESS_RELEASE".equals(kind) || "NEWS".equals(kind);
    }

    /** Lower case, letters and digits only, single spaces; null if too short to be distinctive. */
    public static String key(String title) {
        if (title == null) return null;
        String t = title.replace("…", " ").replace("...", " ");
        String k = t.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip();
        if (k.length() > MAX_KEY) k = k.substring(0, MAX_KEY).strip();
        return k.length() < MIN_KEY ? null : k;
    }

    /** Same key, or one is a cut-off version of the other. */
    public static boolean sameTitle(String a, String b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        String shorter = a.length() <= b.length() ? a : b, longer = shorter == a ? b : a;
        return shorter.length() >= MIN_PREFIX && longer.startsWith(shorter);
    }

    /**
     * Whether a new item is a copy of a stored one (keys from {@link #key}, already known to match by title):
     * tickers agree, or it comes from another source within a day with a distinctive headline.
     */
    public static boolean sameStory(String key, List<String> symbols, String sourceId, Instant published,
                                    String otherKey, List<String> otherSymbols, String otherSourceId, Instant otherPublished) {
        if (!sameTitle(key, otherKey)) return false;
        if (compatibleSymbols(symbols, otherSymbols)) return true;
        // the same source with other tickers is another story (e.g. "X Adjusts Price Target on Y" for two banks)
        return !Objects.equals(sourceId, otherSourceId)
                && Math.min(key.length(), otherKey.length()) >= MIN_CROSS_SOURCE_KEY
                && Duration.between(published, otherPublished).abs().compareTo(CROSS_SOURCE_WINDOW) <= 0;
    }

    /** Aggregators (Alpaca/Benzinga) reword a company's release and publish it within minutes, rarely hours later. */
    public static final Duration REWRITE_WINDOW = Duration.ofHours(2);
    /** significant words both headlines share, besides the company's name ... */
    public static final int REWRITE_MIN_WORDS = 2;
    /** ... and as a share of the shorter headline's significant words */
    public static final double REWRITE_MIN_SHARE = 0.25;
    /** too common in headlines to tell two stories apart */
    private static final Set<String> STOP = Set.of("announces", "announce", "announced", "announcement", "reports",
            "report", "reported", "company", "corporation", "limited", "holdings", "holding", "group", "with", "from",
            "into", "their", "this", "that", "will", "have", "after", "over", "amid", "shares", "stock", "nasdaq", "update",
            "updates", "otcqb", "today", "about", "more", "than");

    /** A headline as compared by {@link #rewrite}. */
    public record Headline(String title, String kind, List<String> symbols, @Nullable String sourceId, Instant published) {}

    /**
     * Whether two items are one story worded differently by two sources, typically a company's press release and the
     * news service's version of it ("Holley Performance Brands Amends Senior Secured Credit Agreement" for "Operational
     * Execution and Debt Reduction Enable Holley to Amend Credit Agreement, …"): different sources, one of them a news
     * service (two releases of a company are compared by headline only), a common ticker, within
     * {@link #REWRITE_WINDOW}, and enough significant words in common once the company's name is left out
     * ({@code companyWords}, e.g. from the SEC's company list; the first two words of each headline count as the
     * company's name too, as headlines start with it).
     */
    public static boolean rewrite(Headline a, Headline b, Collection<String> companyWords) {
        if (Objects.equals(a.sourceId(), b.sourceId())) return false;
        if (!applies(a.kind()) || !applies(b.kind())) return false;
        if (!"NEWS".equals(a.kind()) && !"NEWS".equals(b.kind())) return false;
        if (a.symbols().isEmpty() || b.symbols().isEmpty() || a.symbols().stream().noneMatch(b.symbols()::contains)) return false;
        if (Duration.between(a.published(), b.published()).abs().compareTo(REWRITE_WINDOW) > 0) return false;
        Set<String> ignore = new HashSet<>();
        for (String w : companyWords) ignore.addAll(stems(w, Set.of(), Integer.MAX_VALUE));
        for (String sym : a.symbols()) ignore.add(stem(sym.toLowerCase(Locale.ROOT)));
        ignore.addAll(stems(a.title(), Set.of(), 2));
        ignore.addAll(stems(b.title(), Set.of(), 2));
        Set<String> x = stems(a.title(), ignore, Integer.MAX_VALUE), y = stems(b.title(), ignore, Integer.MAX_VALUE);
        Set<String> common = new HashSet<>(x);
        common.retainAll(y);
        int smaller = Math.min(x.size(), y.size());
        return common.size() >= REWRITE_MIN_WORDS && smaller > 0 && common.size() >= REWRITE_MIN_SHARE * smaller;
    }

    /**
     * Significant words of a text, cut to 5 letters so word forms match ("amends"/"amend", "indexes"/"index"): at
     * least 4 letters, no numbers, no {@link #STOP} words, none in {@code ignore}; only the first {@code max} words
     * are looked at.
     */
    static Set<String> stems(String text, Set<String> ignore, int max) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        String[] words = text.toLowerCase(Locale.ROOT).replace("’", "'").replaceAll("'s\\b", "").split("[^a-z0-9]+");
        int seen = 0;
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (seen++ >= max) break;
            if (w.length() < 4 || STOP.contains(w) || w.chars().allMatch(Character::isDigit)) continue;
            String s = stem(w);
            if (!ignore.contains(s)) out.add(s);
        }
        return out;
    }

    private static String stem(String w) {
        return w.length() > 5 ? w.substring(0, 5) : w;
    }

    /** Different companies can issue identically titled releases: tickers must not contradict (one side may have none). */
    public static boolean compatibleSymbols(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) return true;
        Set<String> s = new HashSet<>(a);
        return b.stream().anyMatch(s::contains);
    }
}
