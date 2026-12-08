package dev.momentumdesk.journal;

import dev.momentumdesk.broker.BrokerAccount;
import dev.momentumdesk.broker.BrokerAccountRepository;
import dev.momentumdesk.broker.BrokerModels.Fill;
import dev.momentumdesk.broker.BrokerRegistry;
import dev.momentumdesk.common.ApiException;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.util.*;

/**
 * Imports a broker's execution history into the journal as closed round trips (FIFO).
 * Re-running it is safe: trips are matched by their fill ids, so setup, notes and fees entered by hand are kept,
 * new trips are added and trips that no longer exist at the broker are removed.
 */
@Singleton
public class TradeImportService {

    @Serdeable
    public record ImportResult(int fills, int added, int updated, int removed, int openPositions, int skippedFractional) {}

    private final BrokerAccountRepository accounts;
    private final BrokerRegistry registry;
    private final JournalRepository journal;

    public TradeImportService(BrokerAccountRepository accounts, BrokerRegistry registry, JournalRepository journal) {
        this.accounts = accounts;
        this.registry = registry;
        this.journal = journal;
    }

    public static String source(BrokerAccount a) {
        return a.type().name() + "#" + a.id();
    }

    public ImportResult importFrom(Long userId, Long brokerAccountId) {
        BrokerAccount account = accounts.findByIdAndUserId(brokerAccountId, userId)
                .orElseThrow(() -> ApiException.notFound("Broker account"));
        List<Fill> fills = registry.connectorFor(account).fills();
        FifoMatcher.Result matched = FifoMatcher.match(fills);
        String source = source(account);

        Map<String, JournalEntry> existing = new HashMap<>();
        for (JournalEntry e : journal.findByUserIdAndSource(userId, source)) existing.put(e.externalRef(), e);

        int added = 0, updated = 0, skipped = 0;
        Set<String> seen = new HashSet<>();
        for (FifoMatcher.RoundTrip t : matched.trips()) {
            BigDecimal q = t.qty();
            if (q.stripTrailingZeros().scale() > 0) { // the journal tracks whole shares
                skipped++;
                continue;
            }
            seen.add(t.ref());
            JournalEntry old = existing.get(t.ref());
            JournalEntry e = new JournalEntry(old == null ? null : old.id(), userId, t.symbol(), t.side(), q.longValueExact(),
                    t.entryPrice(), t.exitPrice(), t.entryTime(), t.exitTime(),
                    old == null ? null : old.setup(), old == null ? null : old.notes(),
                    old == null ? BigDecimal.ZERO : old.fees(), source, t.ref(), old == null ? null : old.createdAt());
            if (old == null) {
                journal.save(e);
                added++;
            } else if (!sameTrade(old, e)) {
                journal.update(e);
                updated++;
            }
        }
        int removed = 0;
        for (JournalEntry e : existing.values()) {
            if (!seen.contains(e.externalRef())) {
                journal.delete(e);
                removed++;
            }
        }
        return new ImportResult(fills.size(), added, updated, removed, matched.open().size(), skipped);
    }

    private static boolean sameTrade(JournalEntry a, JournalEntry b) {
        return a.qty() == b.qty() && a.entryPrice().compareTo(b.entryPrice()) == 0
                && a.exitPrice() != null && a.exitPrice().compareTo(b.exitPrice()) == 0
                && a.entryTime().equals(b.entryTime()) && Objects.equals(a.exitTime(), b.exitTime());
    }
}
