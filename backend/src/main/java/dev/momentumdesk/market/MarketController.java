package dev.momentumdesk.market;

import dev.momentumdesk.auth.CurrentUser;
import dev.momentumdesk.common.ApiException;
import dev.momentumdesk.market.MarketModels.Bar;
import dev.momentumdesk.market.MarketModels.Snapshot;
import dev.momentumdesk.market.recorder.PriceBarStore;
import dev.momentumdesk.market.recorder.RecorderSettings;
import java.time.Duration;
import java.time.Instant;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Controller("/api/market")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class MarketController {
    private static final Logger log = LoggerFactory.getLogger(MarketController.class);

    @Serdeable
    public record SymbolInfo(String symbol, String companyName, Long floatShares, Long sharesOutstanding,
                             String floatSource, Snapshot snapshot) {}

    private final BrokerMarketData markets;
    private final FundamentalsService fundamentals;
    private final MarketStreamService stream;
    private final PriceBarStore recorded;
    private final RecorderSettings recording;

    public MarketController(BrokerMarketData markets, FundamentalsService fundamentals, MarketStreamService stream,
                            PriceBarStore recorded, RecorderSettings recording) {
        this.recorded = recorded;
        this.recording = recording;
        this.markets = markets;
        this.fundamentals = fundamentals;
        this.stream = stream;
    }

    private static String sym(String s) {
        String u = s.trim().toUpperCase();
        if (!u.matches("[A-Z.]{1,10}")) throw ApiException.badRequest("Invalid symbol");
        return u;
    }

    /** Data always comes from the market of the broker account selected in the UI. */
    private MarketData market(Authentication auth, Long broker) {
        if (broker == null) throw ApiException.badRequest("Select a broker (Alpaca or IBKR) to load market data");
        return markets.forAccount(CurrentUser.id(auth), broker);
    }

    private static final Map<String, Duration> INTRADAY = Map.of("1Min", Duration.ofMinutes(1), "5Min", Duration.ofMinutes(5),
            "15Min", Duration.ofMinutes(15), "1Hour", Duration.ofHours(1));

    /**
     * Chart bars. 1Min covers the latest session from 4:00 ET. Bars recorded after a press release (PriceRecorder)
     * precede the broker's: on the recorded timeframe, and combined into larger intraday ones.
     */
    @Get("/bars/{symbol}")
    public List<ChartBar> bars(Authentication auth, @PathVariable String symbol,
                          @QueryValue(defaultValue = "1Min") String timeframe, @Nullable @QueryValue Long broker) {
        ChartRange.lookback(timeframe);
        String s = sym(symbol);
        List<Bar> bars = market(auth, broker).bars(s, timeframe);
        Duration chart = INTRADAY.get(timeframe), stored = recording.barLength();
        if (chart == null || chart.compareTo(stored) < 0 || chart.toMillis() % stored.toMillis() != 0) return withRecorded(List.of(), bars);
        try {
            List<Bar> rec = recorded.bars(s, recording.timeframe(), bars.isEmpty() ? null : bars.getFirst().t(), recording.retention());
            return withRecorded(chart.equals(stored) ? rec : combine(rec, chart), bars);
        } catch (Exception e) {
            log.warn("Recorded bars of {} unavailable: {}", s, e.getMessage());
            return withRecorded(List.of(), bars);
        }
    }

    /** Bars combined into bars of {@code length}, aligned to UTC multiples of it (as Alpaca's are). */
    static List<Bar> combine(List<Bar> bars, Duration length) {
        long len = length.toMillis();
        List<Bar> out = new ArrayList<>();
        Bar cur = null;
        double pv = 0;
        for (Bar b : bars) {
            Instant start = Instant.ofEpochMilli(Math.floorDiv(b.t().toEpochMilli(), len) * len);
            if (cur != null && cur.t().equals(start)) {
                pv += b.vw() * b.v();
                long v = cur.v() + b.v();
                cur = new Bar(start, cur.o(), Math.max(cur.h(), b.h()), Math.min(cur.l(), b.l()), b.c(), v, v > 0 ? pv / v : b.c());
            } else {
                if (cur != null) out.add(cur);
                pv = b.vw() * b.v();
                cur = new Bar(start, b.o(), b.h(), b.l(), b.c(), b.v(), b.vw());
            }
        }
        if (cur != null) out.add(cur);
        return out;
    }

    /** A chart bar; recorded = true for bars from the price recorder's history (drawn in muted colours), else absent. */
    @Serdeable
    public record ChartBar(Instant t, double o, double h, double l, double c, long v, double vw, @Nullable Boolean recorded) {
        static ChartBar of(Bar b, boolean recorded) {
            return new ChartBar(b.t(), b.o(), b.h(), b.l(), b.c(), b.v(), b.vw(), recorded ? Boolean.TRUE : null);
        }
    }

    /** Recorded bars before the broker's first one, then the broker's bars (the broker's data wins where both exist). */
    static List<ChartBar> withRecorded(List<Bar> recorded, List<Bar> broker) {
        List<ChartBar> out = new ArrayList<>(recorded.size() + broker.size());
        for (Bar b : recorded) if (broker.isEmpty() || b.t().isBefore(broker.getFirst().t())) out.add(ChartBar.of(b, true));
        for (Bar b : broker) out.add(ChartBar.of(b, false));
        return out;
    }

    /** Last price, bid/ask and day bars; polled by the chart and tape for live updates. */
    @Get("/quote/{symbol}")
    public Snapshot quote(Authentication auth, @PathVariable String symbol, @Nullable @QueryValue Long broker) {
        String s = sym(symbol);
        return market(auth, broker).snapshot(s).orElseThrow(() -> ApiException.notFound("Symbol " + s));
    }

    @Get("/symbol/{symbol}")
    public SymbolInfo info(Authentication auth, @PathVariable String symbol, @Nullable @QueryValue Long broker) {
        String s = sym(symbol);
        fundamentals.request(List.of(s));
        Snapshot snap = market(auth, broker).snapshot(s).orElseThrow(() -> ApiException.notFound("Symbol " + s));
        var f = fundamentals.get(s);
        return new SymbolInfo(s, f.map(SymbolFundamentals::companyName).orElse(null),
                f.map(SymbolFundamentals::effectiveFloat).orElse(null),
                f.map(SymbolFundamentals::sharesOutstanding).orElse(null),
                f.map(SymbolFundamentals::source).orElse(null), snap);
    }

    /** Ask the realtime stream to include this symbol (chart / tape opened). */
    @Post("/focus/{symbol}")
    @Status(HttpStatus.NO_CONTENT)
    public void focus(@PathVariable String symbol) {
        stream.focus(sym(symbol));
    }
}
