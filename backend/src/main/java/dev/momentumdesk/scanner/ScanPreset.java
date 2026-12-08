package dev.momentumdesk.scanner;

import java.util.Comparator;
import java.util.function.BiPredicate;

public enum ScanPreset {
    MOMENTUM("Five pillars", "Price in range, up big, high relative volume, low float, fresh news",
            (c, k) -> ScannerFilter.inPrice(c, k) && c.changePct() >= k.minChangePct()
                    && (c.relVolume() == null || c.relVolume() >= k.minRelVolume())
                    && (c.floatShares() == null || c.floatShares() <= k.maxFloat())
                    && c.volume() >= k.minVolume() && (!k.requireNews() || c.hasNews()),
            Comparator.comparingDouble(ScanCandidate::score).reversed()),

    TOP_GAINERS("Top gainers", "Biggest % gainers in your price range",
            (c, k) -> ScannerFilter.inPrice(c, k) && c.changePct() > 0 && c.volume() >= k.minVolume(),
            Comparator.comparingDouble(ScanCandidate::changePct).reversed()),

    GAPPERS("Gap scanner", "Gapping up from yesterday's close (best before the open)",
            (c, k) -> ScannerFilter.inPrice(c, k) && c.gapPct() >= Math.max(4, k.minChangePct() / 2),
            Comparator.comparingDouble(ScanCandidate::gapPct).reversed()),

    HIGH_OF_DAY("High of day", "Trading within 2% of the high of day and up on the day",
            (c, k) -> ScannerFilter.inPrice(c, k) && c.nearHighOfDay() && c.changePct() >= k.minChangePct()
                    && c.volume() >= k.minVolume(),
            Comparator.comparingDouble((ScanCandidate c) -> c.change5mPct() == null ? 0 : c.change5mPct()).reversed()),

    RUNNING_UP("Running up", "Up 2%+ in the last 5 minutes",
            (c, k) -> ScannerFilter.inPrice(c, k) && c.change5mPct() != null && c.change5mPct() >= 2,
            Comparator.comparingDouble((ScanCandidate c) -> c.change5mPct()).reversed()),

    LOW_FLOAT("Low float", "Known float under your maximum, sorted by change",
            (c, k) -> ScannerFilter.inPrice(c, k) && c.floatShares() != null && c.floatShares() <= k.maxFloat(),
            Comparator.comparingDouble(ScanCandidate::changePct).reversed()),

    NEWS("News movers", "Has a press release / filing in the last 24h",
            (c, k) -> ScannerFilter.inPrice(c, k) && c.hasNews(),
            Comparator.comparing(ScanCandidate::newsTime, Comparator.nullsLast(Comparator.reverseOrder())));

    public final String label;
    public final String description;
    final BiPredicate<ScanCandidate, ScanCriteria> filter;
    final Comparator<ScanCandidate> order;

    ScanPreset(String label, String description, BiPredicate<ScanCandidate, ScanCriteria> filter,
               Comparator<ScanCandidate> order) {
        this.label = label;
        this.description = description;
        this.filter = filter;
        this.order = order;
    }
}
