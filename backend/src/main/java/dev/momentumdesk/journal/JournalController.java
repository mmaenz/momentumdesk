package dev.momentumdesk.journal;

import dev.momentumdesk.auth.UserRepository;
import dev.momentumdesk.profile.SettingsService;
import dev.momentumdesk.reports.EcbRates;
import java.time.LocalDate;
import java.time.ZoneId;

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
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Controller("/api/journal")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class JournalController {

    @Serdeable
    @Introspected
    public record EntryRequest(@NotNull @Pattern(regexp = "[A-Za-z.]{1,10}") String symbol,
                               @NotNull @Pattern(regexp = "LONG|SHORT") String side,
                               @Positive long qty,
                               @NotNull @Positive BigDecimal entryPrice,
                               @Nullable @Positive BigDecimal exitPrice,
                               @NotNull Instant entryTime,
                               @Nullable Instant exitTime,
                               @Nullable @Size(max = 64) String setup,
                               @Nullable @Size(max = 10000) String notes,
                               @Nullable @PositiveOrZero BigDecimal fees,
                               /** currency of entryPrice / exitPrice / fees; EUR is converted to USD at the ECB rate of
                                *  the entry date (entry price) and exit date (exit price, fees). Default USD. */
                               @Nullable @Pattern(regexp = "EUR|USD") String currency) {}

    /**
     * Prices, fees and pnl are USD as traded. currency / pnlConverted / feesConverted: in the user's currency, converted
     * at the ECB rate of the closing date (open trades: today's rate), the same method as the tax report.
     */
    @Serdeable
    public record EntryView(Long id, String symbol, String side, long qty, BigDecimal entryPrice, BigDecimal exitPrice,
                            Instant entryTime, Instant exitTime, String setup, String notes, BigDecimal fees,
                            String source, BigDecimal pnl, String currency, @Nullable BigDecimal pnlConverted,
                            @Nullable BigDecimal feesConverted, BigDecimal entryPriceConverted,
                            @Nullable BigDecimal exitPriceConverted) {
        static EntryView of(JournalEntry e) {
            return new EntryView(e.id(), e.symbol(), e.side(), e.qty(), e.entryPrice(), e.exitPrice(), e.entryTime(),
                    e.exitTime(), e.setup(), e.notes(), e.fees(), e.source(), e.pnl(), "USD", e.pnl(), e.fees(),
                    e.entryPrice(), e.exitPrice());
        }
    }

    /** Amounts in currency; conversionError is set when ECB rates were unavailable and USD is shown instead. */
    @Serdeable
    public record Stats(int trades, int closed, int wins, int losses, BigDecimal winRate, BigDecimal totalPnl,
                        BigDecimal avgWin, BigDecimal avgLoss, BigDecimal profitFactor, BigDecimal largestWin,
                        BigDecimal largestLoss, String currency, @Nullable String conversionError) {}

    private final JournalRepository repo;
    private final TradeImportService importer;
    private final EcbRates ecb;
    private final SettingsService settings;
    private final UserRepository users;

    public JournalController(JournalRepository repo, TradeImportService importer, EcbRates ecb, SettingsService settings,
                             UserRepository users) {
        this.repo = repo;
        this.importer = importer;
        this.ecb = ecb;
        this.settings = settings;
        this.users = users;
    }

    /** Entries in the user's currency; falls back to USD (with the reason) when the ECB service is unreachable. */
    record Converted(List<EntryView> views, String currency, String error) {}

    Converted converted(Long userId) {
        List<JournalEntry> all = repo.findByUserIdOrderByEntryTimeDesc(userId);
        String currency = settings.forUser(userId).currency();
        if ("USD".equals(currency) || all.isEmpty()) {
            return new Converted(all.stream().map(EntryView::of).toList(), "USD", null);
        }
        ZoneId zone = zoneOf(userId);
        try {
            // load the rate history once, from the oldest closing date
            all.stream().map(e -> e.entryTime().atZone(zone).toLocalDate()).min(LocalDate::compareTo).ifPresent(ecb::rateOn);
            List<EntryView> views = all.stream().map(e -> {
                LocalDate exit = day(e, zone), entry = e.entryTime().atZone(zone).toLocalDate();
                return new EntryView(e.id(), e.symbol(), e.side(), e.qty(), e.entryPrice(), e.exitPrice(), e.entryTime(),
                        e.exitTime(), e.setup(), e.notes(), e.fees(), e.source(), e.pnl(), currency,
                        ecb.fromUsd(e.pnl(), currency, exit), ecb.fromUsd(e.fees(), currency, exit),
                        price(e.entryPrice(), entry), e.exitPrice() == null ? null : price(e.exitPrice(), exit));
            }).toList();
            return new Converted(views, currency, null);
        } catch (ApiException ex) {
            return new Converted(all.stream().map(EntryView::of).toList(), "USD", ex.getMessage());
        }
    }

    /** USD price → EUR with 4 decimals (sub-dollar prices need them). */
    private BigDecimal price(BigDecimal usd, LocalDate day) {
        return usd.divide(ecb.usdPerEur(day), 4, java.math.RoundingMode.HALF_UP);
    }

    private ZoneId zoneOf(Long userId) {
        return users.findById(userId).map(u -> {
            try {
                return ZoneId.of(u.timezone());
            } catch (Exception e) {
                return ZoneId.of("America/New_York");
            }
        }).orElse(ZoneId.of("America/New_York"));
    }

    /** A request in EUR becomes USD (what the broker traded), each leg at its own date's ECB rate. */
    private EntryRequest inUsd(Long userId, EntryRequest r) {
        if (r.currency() == null || "USD".equals(r.currency())) return r;
        ZoneId zone = zoneOf(userId);
        LocalDate entryDay = r.entryTime().atZone(zone).toLocalDate();
        LocalDate exitDay = r.exitTime() != null ? r.exitTime().atZone(zone).toLocalDate() : entryDay;
        java.util.function.BiFunction<BigDecimal, LocalDate, BigDecimal> usd = (v, d) ->
                v == null ? null : v.multiply(ecb.usdPerEur(d)).setScale(4, java.math.RoundingMode.HALF_UP);
        return new EntryRequest(r.symbol(), r.side(), r.qty(), usd.apply(r.entryPrice(), entryDay),
                usd.apply(r.exitPrice(), exitDay), r.entryTime(), r.exitTime(), r.setup(), r.notes(),
                r.fees() == null ? null : usd.apply(r.fees(), exitDay).setScale(2, java.math.RoundingMode.HALF_UP), "USD");
    }

    /**
     * Editing a trade shown in EUR: values the user did not change come back as the same EUR figures. Converting them
     * again could shift the stored USD by rounding, so those fields keep their original USD value.
     */
    private EntryRequest keepUnchanged(JournalEntry old, EntryRequest asSent, EntryRequest usd) {
        if (asSent.currency() == null || "USD".equals(asSent.currency())) return usd;
        ZoneId zone = zoneOf(old.userId());
        LocalDate entryDay = old.entryTime().atZone(zone).toLocalDate();
        LocalDate exitDay = day(old, zone);
        boolean sameDates = old.entryTime().equals(asSent.entryTime()) && java.util.Objects.equals(old.exitTime(), asSent.exitTime());
        if (!sameDates) return usd;
        BigDecimal entry = same(asSent.entryPrice(), price(old.entryPrice(), entryDay)) ? old.entryPrice() : usd.entryPrice();
        BigDecimal exit = old.exitPrice() != null && same(asSent.exitPrice(), price(old.exitPrice(), exitDay)) ? old.exitPrice() : usd.exitPrice();
        BigDecimal fees = same(asSent.fees(), ecb.fromUsd(old.fees(), "EUR", exitDay)) ? old.fees() : usd.fees();
        return new EntryRequest(usd.symbol(), usd.side(), usd.qty(), entry, exit, usd.entryTime(), usd.exitTime(),
                usd.setup(), usd.notes(), fees, "USD");
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a != null && b != null && a.compareTo(b) == 0;
    }

    private static LocalDate day(JournalEntry e, ZoneId zone) {
        return (e.exitTime() != null ? e.exitTime() : Instant.now()).atZone(zone).toLocalDate();
    }

    /** Pulls the broker's execution history and records it as round trips. */
    @Post("/import/{brokerAccountId}")
    public TradeImportService.ImportResult importTrades(Authentication auth, @PathVariable Long brokerAccountId) {
        return importer.importFrom(CurrentUser.id(auth), brokerAccountId);
    }

    @Get
    public List<EntryView> list(Authentication auth) {
        return converted(CurrentUser.id(auth)).views();
    }

    @Post
    public EntryView create(Authentication auth, @Valid @Body EntryRequest r) {
        Long uid = CurrentUser.id(auth);
        return EntryView.of(repo.save(toEntry(null, uid, null, null, null, inUsd(uid, r))));
    }

    @Put("/{id}")
    public EntryView update(Authentication auth, @PathVariable Long id, @Valid @Body EntryRequest r) {
        JournalEntry old = load(auth, id);
        return EntryView.of(repo.update(toEntry(old.id(), old.userId(), old.createdAt(), old.source(), old.externalRef(),
                keepUnchanged(old, r, inUsd(old.userId(), r)))));
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void delete(Authentication auth, @PathVariable Long id) {
        repo.delete(load(auth, id));
    }

    private JournalEntry load(Authentication auth, Long id) {
        return repo.findByIdAndUserId(id, CurrentUser.id(auth)).orElseThrow(() -> ApiException.notFound("Journal entry"));
    }

    private static JournalEntry toEntry(Long id, Long userId, Instant createdAt, String source, String externalRef,
                                        EntryRequest r) {
        return new JournalEntry(id, userId, r.symbol().toUpperCase(), r.side(), r.qty(), r.entryPrice(), r.exitPrice(),
                r.entryTime(), r.exitTime(), r.setup(), r.notes(), r.fees() == null ? BigDecimal.ZERO : r.fees(),
                source, externalRef, createdAt);
    }

    @Get("/stats")
    public Stats stats(Authentication auth) {
        Converted c = converted(CurrentUser.id(auth));
        return computeStats(c.views(), c.currency(), c.error());
    }

    static Stats computeStats(List<EntryView> all, String currency, String error) {
        List<BigDecimal> pnls = all.stream().filter(e -> e.exitTime() != null).map(EntryView::pnlConverted)
                .filter(Objects::nonNull).toList();
        List<BigDecimal> wins = pnls.stream().filter(p -> p.signum() > 0).toList();
        List<BigDecimal> losses = pnls.stream().filter(p -> p.signum() < 0).toList();
        BigDecimal grossWin = wins.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal grossLoss = losses.stream().reduce(BigDecimal.ZERO, BigDecimal::add).abs();
        return new Stats(all.size(), pnls.size(), wins.size(), losses.size(),
                pnls.isEmpty() ? null : BigDecimal.valueOf(wins.size() * 100.0 / pnls.size()).setScale(1, RoundingMode.HALF_UP),
                pnls.stream().reduce(BigDecimal.ZERO, BigDecimal::add),
                wins.isEmpty() ? null : grossWin.divide(BigDecimal.valueOf(wins.size()), 2, RoundingMode.HALF_UP),
                losses.isEmpty() ? null : grossLoss.divide(BigDecimal.valueOf(losses.size()), 2, RoundingMode.HALF_UP).negate(),
                grossLoss.signum() == 0 ? null : grossWin.divide(grossLoss, 2, RoundingMode.HALF_UP),
                wins.stream().max(BigDecimal::compareTo).orElse(null),
                losses.stream().min(BigDecimal::compareTo).orElse(null), currency, error);
    }
}
