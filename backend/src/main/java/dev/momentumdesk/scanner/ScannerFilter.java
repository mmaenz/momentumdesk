package dev.momentumdesk.scanner;

import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

public final class ScannerFilter {
    private ScannerFilter() {}

    /** Which of the five momentum criteria a candidate meets. Unknown values count as not met. */
    @Serdeable
    public record Pillars(boolean price, boolean change, boolean relVolume, boolean lowFloat, boolean news) {
        public int count() {
            return (price ? 1 : 0) + (change ? 1 : 0) + (relVolume ? 1 : 0) + (lowFloat ? 1 : 0) + (news ? 1 : 0);
        }
    }

    @Serdeable
    public record ScanRow(ScanCandidate c, Pillars pillars, int pillarCount, boolean recommended) {}

    static boolean inPrice(ScanCandidate c, ScanCriteria k) {
        return c.price() >= k.minPrice() && c.price() <= k.maxPrice();
    }

    public static Pillars pillars(ScanCandidate c, ScanCriteria k) {
        return new Pillars(
                inPrice(c, k),
                c.changePct() >= k.minChangePct(),
                c.relVolume() != null && c.relVolume() >= k.minRelVolume(),
                c.floatShares() != null && c.floatShares() <= k.maxFloat(),
                c.hasNews());
    }

    public static List<ScanRow> apply(List<ScanCandidate> all, ScanCriteria k, ScanPreset preset, int limit) {
        return all.stream()
                .filter(c -> preset.filter.test(c, k))
                .sorted(preset.order)
                .limit(limit)
                .map(c -> {
                    Pillars p = pillars(c, k);
                    return new ScanRow(c, p, p.count(), p.count() == 5);
                })
                .toList();
    }
}
