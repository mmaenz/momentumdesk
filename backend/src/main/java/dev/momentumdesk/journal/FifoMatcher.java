package dev.momentumdesk.journal;

import dev.momentumdesk.broker.BrokerModels.Fill;
import dev.momentumdesk.broker.BrokerModels.Side;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Turns an execution history into closed round trips, first-in first-out per symbol.
 * A buy first covers open short lots, a sell first closes open long lots; any remainder opens a new lot.
 */
public final class FifoMatcher {
    private FifoMatcher() {}

    /** ref = "<opening fill id>><closing fill id>", unique per pair of fills. */
    public record RoundTrip(String symbol, String side, BigDecimal qty, BigDecimal entryPrice, Instant entryTime,
                            BigDecimal exitPrice, Instant exitTime, String ref) {}

    public record OpenLot(String symbol, String side, BigDecimal qty, BigDecimal price, Instant time) {}

    public record Result(List<RoundTrip> trips, List<OpenLot> open) {}

    private static final class Lot {
        final Fill fill;
        BigDecimal remaining;

        Lot(Fill fill, BigDecimal remaining) {
            this.fill = fill;
            this.remaining = remaining;
        }
    }

    public static Result match(List<Fill> fills) {
        List<Fill> sorted = new ArrayList<>(fills);
        sorted.sort(Comparator.comparing(Fill::time).thenComparing(Fill::id));
        Map<String, Deque<Lot>> longs = new HashMap<>();
        Map<String, Deque<Lot>> shorts = new HashMap<>();
        List<RoundTrip> trips = new ArrayList<>();

        for (Fill f : sorted) {
            if (f.qty() == null || f.qty().signum() <= 0 || f.price() == null) continue;
            boolean buy = f.side() == Side.BUY;
            Deque<Lot> against = (buy ? shorts : longs).computeIfAbsent(f.symbol(), k -> new ArrayDeque<>());
            BigDecimal left = f.qty();
            while (left.signum() > 0 && !against.isEmpty()) {
                Lot lot = against.peekFirst();
                BigDecimal q = lot.remaining.min(left);
                trips.add(new RoundTrip(f.symbol(), buy ? "SHORT" : "LONG", q, lot.fill.price(), lot.fill.time(),
                        f.price(), f.time(), lot.fill.id() + ">" + f.id()));
                lot.remaining = lot.remaining.subtract(q);
                left = left.subtract(q);
                if (lot.remaining.signum() == 0) against.pollFirst();
            }
            if (left.signum() > 0) {
                (buy ? longs : shorts).computeIfAbsent(f.symbol(), k -> new ArrayDeque<>()).addLast(new Lot(f, left));
            }
        }
        List<OpenLot> open = new ArrayList<>();
        longs.forEach((s, q) -> q.forEach(l -> open.add(new OpenLot(s, "LONG", l.remaining, l.fill.price(), l.fill.time()))));
        shorts.forEach((s, q) -> q.forEach(l -> open.add(new OpenLot(s, "SHORT", l.remaining, l.fill.price(), l.fill.time()))));
        return new Result(trips, open);
    }
}
