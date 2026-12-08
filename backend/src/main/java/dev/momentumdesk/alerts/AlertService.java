package dev.momentumdesk.alerts;

import dev.momentumdesk.market.MarketModels.Trade;
import dev.momentumdesk.market.MarketStreamService;
import dev.momentumdesk.realtime.Hub;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.runtime.event.annotation.EventListener;
import dev.momentumdesk.system.SetupCommand;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/** Checks active price alerts against every streamed trade and notifies the owner on /user/queue/alerts. */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class AlertService {
    private final PriceAlertRepository repo;
    private final MarketStreamService stream;
    private final Hub hub;
    private final Map<String, List<PriceAlert>> active = new ConcurrentHashMap<>();

    public AlertService(PriceAlertRepository repo, MarketStreamService stream, Hub hub) {
        this.repo = repo;
        this.stream = stream;
        this.hub = hub;
    }

    @EventListener
    void start(StartupEvent e) {
        stream.addListener(this::onTrade);
        reload();
    }

    public synchronized void reload() {
        active.clear();
        active.putAll(repo.findByActiveTrue().stream()
                .collect(Collectors.groupingBy(PriceAlert::symbol, Collectors.toCollection(CopyOnWriteArrayList::new))));
        stream.setAlertSymbols(active.keySet());
    }

    private void onTrade(Trade t) {
        List<PriceAlert> list = active.get(t.symbol());
        if (list == null) return;
        boolean changed = false;
        for (PriceAlert a : list) {
            if (!a.hit(t.price())) continue;
            list.remove(a);
            repo.update(a.triggered(Instant.now()));
            changed = true;
            hub.sendToUser(String.valueOf(a.userId()), "/user/queue/alerts", Map.of(
                    "type", "PRICE", "alertId", a.id(), "symbol", a.symbol(), "direction", a.direction(),
                    "target", a.price(), "price", t.price(), "time", String.valueOf(t.time())));
        }
        if (changed) reload();
    }
}
