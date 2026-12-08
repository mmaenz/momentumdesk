package dev.momentumdesk.ai;

import dev.momentumdesk.market.AlpacaDataClient;
import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Snapshot;
import dev.momentumdesk.news.NewsItem;
import dev.momentumdesk.profile.SettingsService;
import dev.momentumdesk.profile.UserSettings;
import dev.momentumdesk.reports.EcbRates;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The automatic rating only rates news of stocks the user could trade: at least one ticker priced within the user's
 * scanner price range, widened by 10 % on both sides. Items whose tickers all have a known price outside it are
 * recorded in {@code news_rating_skips} (so the sweep doesn't fetch them again); items without any known price (e.g.
 * foreign or OTC listings Alpaca has no quote for) are rated. Prices: Alpaca snapshots, cached 5 minutes.
 */
@Singleton
public class RatingPriceFilter {
    private static final Logger log = LoggerFactory.getLogger(RatingPriceFilter.class);
    static final double MARGIN = 0.10;
    private static final Duration PRICE_TTL = Duration.ofMinutes(5);

    /** Price range in USD; a price of 0 or less means unknown. */
    record Range(double min, double max) {
        boolean contains(double price) {
            return price >= min && price <= max;
        }
    }

    /** What to do with one item: rate it, or skip it because of this ticker's price. */
    record Decision(boolean rate, String symbol, double price) {}

    private record Cached(double price, Instant at) {}

    private final SettingsService settings;
    private final EcbRates ecb;
    private final AlpacaDataClient alpaca;
    private final JdbcOperations jdbc;
    private final Map<String, Cached> prices = new ConcurrentHashMap<>();

    public RatingPriceFilter(SettingsService settings, EcbRates ecb, AlpacaDataClient alpaca, JdbcOperations jdbc) {
        this.settings = settings;
        this.ecb = ecb;
        this.alpaca = alpaca;
        this.jdbc = jdbc;
    }

    /** The scanner's price range (in the user's currency) in USD, widened by {@link #MARGIN}. */
    static Range range(UserSettings s, double usdPerUnit) {
        return new Range(s.minPrice().doubleValue() * usdPerUnit * (1 - MARGIN),
                s.maxPrice().doubleValue() * usdPerUnit * (1 + MARGIN));
    }

    /** Rate if a ticker is in range or no ticker has a known price; skip if all known prices are outside. */
    static Decision decide(List<String> symbols, Map<String, Double> known, Range r) {
        String firstOut = null;
        double firstOutPrice = 0;
        for (String s : symbols) {
            Double p = known.get(s);
            if (p == null || p <= 0) continue;
            if (r.contains(p)) return new Decision(true, s, p);
            if (firstOut == null) {
                firstOut = s;
                firstOutPrice = p;
            }
        }
        return firstOut == null ? new Decision(true, null, 0) : new Decision(false, firstOut, firstOutPrice);
    }

    /** The items worth rating for this user; the others are recorded as skipped. On any error all items are kept. */
    public List<NewsItem> keep(Long userId, List<NewsItem> items) {
        if (items.isEmpty() || !alpaca.configured()) return items;
        try {
            UserSettings s = settings.forUser(userId);
            Range r = range(s, usdPerUnit(s.currency()));
            Map<String, Double> known = prices(items.stream().flatMap(n -> n.symbolList().stream()).distinct().toList());
            List<NewsItem> out = new ArrayList<>();
            List<Object[]> skipped = new ArrayList<>();
            for (NewsItem n : items) {
                Decision d = decide(n.symbolList(), known, r);
                if (d.rate()) out.add(n);
                else skipped.add(new Object[]{n.id(), d.symbol(), d.price()});
            }
            if (!skipped.isEmpty()) {
                skip(userId, skipped);
                log.debug("AI rating of user {}: {} item(s) skipped, price outside {}-{} USD", userId, skipped.size(),
                        Math.round(r.min() * 100) / 100.0, Math.round(r.max() * 100) / 100.0);
            }
            return out;
        } catch (Exception e) {
            log.warn("AI rating price filter unavailable, rating without it: {}", e.getMessage());
            return items;
        }
    }

    /**
     * Whether a ticker of the item is priced within minUsd..maxUsd, or no ticker has a known price (like the rating).
     * Nothing is recorded; on any error true.
     */
    public boolean inRange(NewsItem item, double minUsd, double maxUsd) {
        if (!alpaca.configured() || item.symbolList().isEmpty()) return true;
        try {
            return decide(item.symbolList(), prices(item.symbolList()), new Range(minUsd, maxUsd)).rate();
        } catch (Exception e) {
            return true;
        }
    }

    private double usdPerUnit(String currency) {
        if (!"EUR".equals(currency)) return 1;
        try {
            BigDecimal rate = ecb.usdPerEur(LocalDate.now(ZoneId.of("Europe/Berlin")));
            return rate == null ? 1 : rate.doubleValue();
        } catch (Exception e) {
            return 1; // like the scanner: ECB unreachable, the 10 % margin absorbs most of the difference
        }
    }

    /** Latest prices of the symbols (last trade, else today's or the previous close); 0 if Alpaca has none. */
    private Map<String, Double> prices(List<String> symbols) {
        Instant now = Instant.now();
        Map<String, Double> out = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (String s : symbols) {
            Cached c = prices.get(s);
            if (c != null && c.at().plus(PRICE_TTL).isAfter(now)) out.put(s, c.price());
            else missing.add(s);
        }
        if (!missing.isEmpty()) {
            Map<String, Snapshot> snaps = alpaca.snapshots(missing);
            if (prices.size() > 5000) prices.clear();
            for (String s : missing) {
                double p = price(snaps.get(s));
                prices.put(s, new Cached(p, now));
                out.put(s, p);
            }
        }
        return out;
    }

    static double price(Snapshot s) {
        if (s == null) return 0;
        if (s.lastPrice() > 0) return s.lastPrice();
        Bar day = s.dailyBar() != null ? s.dailyBar() : s.prevDailyBar();
        return day == null ? 0 : day.c();
    }

    @Transactional
    void skip(Long userId, List<Object[]> rows) {
        jdbc.prepareStatement("""
                INSERT INTO news_rating_skips (news_id, user_id, symbol, price) VALUES (?, ?, ?, ?)
                ON CONFLICT (news_id, user_id) DO NOTHING""", ps -> {
            for (Object[] r : rows) {
                ps.setLong(1, (Long) r[0]);
                ps.setLong(2, userId);
                ps.setString(3, (String) r[1]);
                ps.setBigDecimal(4, BigDecimal.valueOf((Double) r[2]));
                ps.addBatch();
            }
            return ps.executeBatch();
        });
    }
}
