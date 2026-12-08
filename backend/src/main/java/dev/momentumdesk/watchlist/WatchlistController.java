package dev.momentumdesk.watchlist;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.momentumdesk.market.AlpacaDataClient;
import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Snapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Controller("/api/watchlist")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class WatchlistController {
    private static final Logger log = LoggerFactory.getLogger(WatchlistController.class);

    /** An item with its change since it was added (prices in USD; null when unknown). */
    @Serdeable
    public record WatchlistView(Long id, String symbol, @Nullable String note, @Nullable Instant createdAt,
                                @Nullable BigDecimal addedPrice, @Nullable Double lastPrice, @Nullable Double changePct) {}

    @Serdeable
    @Introspected
    public record AddRequest(@NotNull @Pattern(regexp = "[A-Za-z.]{1,10}") String symbol, @Nullable @Size(max = 255) String note) {}

    private final WatchlistRepository repo;
    private final AlpacaDataClient alpaca;

    public WatchlistController(WatchlistRepository repo, AlpacaDataClient alpaca) {
        this.repo = repo;
        this.alpaca = alpaca;
    }

    /** Percent change from {@code from} to {@code to}; null if either is unknown. */
    static Double changePct(BigDecimal from, double to) {
        if (from == null || from.signum() <= 0 || !(to > 0)) return null;
        return BigDecimal.valueOf(to).subtract(from).multiply(BigDecimal.valueOf(100))
                .divide(from, 2, RoundingMode.HALF_UP).doubleValue();
    }

    @Get
    public List<WatchlistView> list(Authentication auth) {
        List<WatchlistItem> items = new ArrayList<>(repo.findByUserIdOrderByCreatedAtDesc(CurrentUser.id(auth)));
        if (items.isEmpty()) return List.of();
        Map<String, Snapshot> snaps = Map.of();
        if (alpaca.configured()) {
            try {
                snaps = alpaca.snapshots(items.stream().map(WatchlistItem::symbol).toList());
            } catch (RuntimeException e) {
                log.debug("Watchlist prices unavailable: {}", e.getMessage());
            }
        }
        List<WatchlistView> out = new ArrayList<>(items.size());
        for (WatchlistItem w : items) {
            if (w.addedPrice() == null) w = backfill(w);
            Snapshot s = snaps.get(w.symbol());
            Double last = s != null && s.lastPrice() > 0 ? s.lastPrice() : null;
            out.add(new WatchlistView(w.id(), w.symbol(), w.note(), w.createdAt(), w.addedPrice(), last,
                    last == null ? null : changePct(w.addedPrice(), last)));
        }
        return out;
    }

    /**
     * Items added before prices were stored (or while none was available): the price at the time they were added,
     * from Alpaca's history (the first minute bar from then on, else that day's open).
     */
    private WatchlistItem backfill(WatchlistItem w) {
        if (!alpaca.configured() || w.createdAt() == null) return w;
        try {
            String feed = alpaca.historyFeed();
            Instant from = w.createdAt();
            Instant end = alpaca.endFor(feed);
            if (end != null && !end.isAfter(from)) return w; // too recent for the delayed history: next time
            List<Bar> bars = alpaca.bars(w.symbol(), "1Min", from, minOf(end, from.plus(Duration.ofDays(4))), feed);
            if (bars.isEmpty()) {
                Instant day = dev.momentumdesk.market.MarketClock.startOfDay(dev.momentumdesk.market.MarketClock.dateOf(from));
                bars = alpaca.bars(w.symbol(), "1Day", day, end, feed);
            }
            if (bars.isEmpty()) return w;
            BigDecimal price = BigDecimal.valueOf(bars.getFirst().o()).setScale(4, RoundingMode.HALF_UP);
            return repo.update(new WatchlistItem(w.id(), w.userId(), w.symbol(), w.note(), w.createdAt(), price));
        } catch (RuntimeException e) {
            log.debug("No price history for watchlist item {}: {}", w.symbol(), e.getMessage());
            return w;
        }
    }

    private static Instant minOf(Instant a, Instant b) {
        return a == null ? b : (a.isBefore(b) ? a : b);
    }

    /** The current price, stored as the reference for the change since adding (null: filled in later). */
    private BigDecimal currentPrice(String sym) {
        if (!alpaca.configured()) return null;
        try {
            return alpaca.snapshot(sym).filter(s -> s.lastPrice() > 0)
                    .map(s -> BigDecimal.valueOf(s.lastPrice()).setScale(4, RoundingMode.HALF_UP)).orElse(null);
        } catch (RuntimeException e) {
            log.debug("No price for {}: {}", sym, e.getMessage());
            return null;
        }
    }

    /** Adding a symbol that is already on the list keeps its date and reference price. */
    @Post
    public WatchlistItem add(Authentication auth, @Valid @Body AddRequest r) {
        Long uid = CurrentUser.id(auth);
        String sym = r.symbol().toUpperCase();
        return repo.findByUserIdAndSymbol(uid, sym)
                .map(w -> repo.update(new WatchlistItem(w.id(), uid, sym, r.note(), w.createdAt(), w.addedPrice())))
                .orElseGet(() -> repo.save(new WatchlistItem(null, uid, sym, r.note(), null, currentPrice(sym))));
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void remove(Authentication auth, @PathVariable Long id) {
        repo.delete(repo.findByIdAndUserId(id, CurrentUser.id(auth)).orElseThrow(() -> ApiException.notFound("Watchlist item")));
    }
}
