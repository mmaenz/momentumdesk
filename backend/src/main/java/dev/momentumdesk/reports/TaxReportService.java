package dev.momentumdesk.reports;

import dev.momentumdesk.auth.UserRepository;
import dev.momentumdesk.broker.BrokerAccount;
import dev.momentumdesk.broker.BrokerAccountRepository;
import dev.momentumdesk.common.ApiException;
import dev.momentumdesk.journal.TradeImportService;
import dev.momentumdesk.journal.JournalEntry;
import dev.momentumdesk.journal.JournalRepository;
import dev.momentumdesk.reports.TaxReport.*;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Singleton
public class TaxReportService {
    public static final Set<String> CURRENCIES = Set.of("USD", "EUR");

    private final JournalRepository journal;
    private final UserRepository users;
    private final CompanyNames names;
    private final EcbRates ecb;
    private final BrokerAccountRepository accounts;

    public TaxReportService(JournalRepository journal, UserRepository users, CompanyNames names, EcbRates ecb,
                            BrokerAccountRepository accounts) {
        this.accounts = accounts;
        this.journal = journal;
        this.users = users;
        this.names = names;
        this.ecb = ecb;
    }

    /** Years that have closed trades, newest first (always includes the current year). */
    public List<Integer> years(Long userId) {
        var u = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        ZoneId zone = zone(u.timezone());
        TreeSet<Integer> years = new TreeSet<>(Comparator.reverseOrder());
        years.add(LocalDate.now(zone).getYear());
        for (JournalEntry e : journal.findByUserIdAndExitTimeIsNotNull(userId)) years.add(e.exitTime().atZone(zone).getYear());
        return List.copyOf(years);
    }

    /**
     * The report of a year. includePaper false (the default for tax): trades imported from paper (simulated) broker
     * accounts are left out; trades entered by hand always count, since only their author knows what they were.
     */
    public TaxReport build(Long userId, int year, String currency, boolean includePaper) {
        if (!CURRENCIES.contains(currency)) throw ApiException.badRequest("Currency must be USD or EUR");
        if (year < 1990 || year > 2200) throw ApiException.badRequest("Invalid year");
        var user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        ZoneId zone = zone(user.timezone());
        Instant from = LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant();
        Instant to = LocalDate.of(year + 1, 1, 1).atStartOfDay(zone).toInstant();
        List<JournalEntry> closed = journal
                .findByUserIdAndExitTimeGreaterThanEqualsAndExitTimeLessThanOrderByExitTimeAsc(userId, from, to)
                .stream().filter(JournalEntry::closed).toList();
        Map<String, String> paper = paperSources(userId);
        int paperTrades = (int) closed.stream().filter(e -> paper.containsKey(e.source())).count();
        if (!includePaper) closed = closed.stream().filter(e -> !paper.containsKey(e.source())).toList();
        boolean eur = currency.equals("EUR");

        Map<String, String> companyCache = new HashMap<>();
        List<Trade> trades = new ArrayList<>();
        int no = 0;
        for (JournalEntry e : closed) {
            BigDecimal q = BigDecimal.valueOf(e.qty());
            boolean isShort = "SHORT".equals(e.side());
            LocalDate openDay = e.entryTime().atZone(zone).toLocalDate();
            LocalDate closeDay = e.exitTime().atZone(zone).toLocalDate();
            // ECB rates are per calendar day in Frankfurt; trade dates in the user's zone are close enough and
            // match what the user sees on the statement.
            BigDecimal fxOpen = eur ? ecb.usdPerEur(openDay) : null;
            BigDecimal fxClose = eur ? ecb.usdPerEur(closeDay) : null;
            BigDecimal openValue = conv(q.multiply(e.entryPrice()), fxOpen);
            BigDecimal closeValue = conv(q.multiply(e.exitPrice()), fxClose);
            BigDecimal cost = isShort ? closeValue : openValue;
            BigDecimal proceeds = isShort ? openValue : closeValue;
            BigDecimal fees = conv(e.fees() == null ? BigDecimal.ZERO : e.fees(), fxClose);
            BigDecimal pnl = proceeds.subtract(cost).subtract(fees);
            long days = ChronoUnit.DAYS.between(openDay, closeDay);
            // US rule: long-term when held for more than one year
            String term = closeDay.isAfter(openDay.plusYears(1)) ? "LONG" : "SHORT";
            String company = companyCache.computeIfAbsent(e.symbol(), names::of);
            trades.add(new Trade(++no, e.symbol(), company, e.side(), e.qty(),
                    e.entryTime().atZone(zone).toLocalDateTime().truncatedTo(ChronoUnit.SECONDS),
                    e.exitTime().atZone(zone).toLocalDateTime().truncatedTo(ChronoUnit.SECONDS),
                    e.entryPrice(), e.exitPrice(), money(cost), money(proceeds), money(fees), money(pnl),
                    days, term, fxOpen, fxClose, sourceLabel(e.source(), paper)));
        }

        String fxNote = eur
                ? "Amounts converted from USD to EUR at the ECB euro reference rate of each transaction date "
                  + "(cost at the purchase date, proceeds at the sale date)."
                : null;
        return new TaxReport(year, currency, zone.getId(), user.displayName(), Instant.now(), summarize(trades),
                months(trades), bySymbol(trades), trades, (int) journal.countByUserIdAndExitTimeIsNull(userId), fxNote,
                includePaper, paperTrades);
    }

    /** Journal source ("ALPACA#3") of each of the user's paper accounts → the account's label. */
    private Map<String, String> paperSources(Long userId) {
        Map<String, String> out = new HashMap<>();
        for (BrokerAccount a : accounts.findByUserIdOrderByIdAsc(userId)) {
            if (a.paper()) out.put(TradeImportService.source(a), a.label());
        }
        return out;
    }

    static String sourceLabel(String source, Map<String, String> paper) {
        if (source == null) return "Manual";
        String s = source.replace('#', ' ');
        return paper.containsKey(source) ? s + " (paper)" : s;
    }

    static Summary summarize(List<Trade> trades) {
        BigDecimal proceeds = sum(trades, Trade::proceeds), cost = sum(trades, Trade::cost), fees = sum(trades, Trade::fees);
        BigDecimal gains = BigDecimal.ZERO, losses = BigDecimal.ZERO, st = BigDecimal.ZERO, lt = BigDecimal.ZERO;
        BigDecimal best = null, worst = null;
        int wins = 0, lost = 0, even = 0;
        for (Trade t : trades) {
            int s = t.pnl().signum();
            if (s > 0) { wins++; gains = gains.add(t.pnl()); }
            else if (s < 0) { lost++; losses = losses.add(t.pnl()); }
            else even++;
            if (t.term().equals("LONG")) lt = lt.add(t.pnl()); else st = st.add(t.pnl());
            if (s > 0 && (best == null || t.pnl().compareTo(best) > 0)) best = t.pnl();
            if (s < 0 && (worst == null || t.pnl().compareTo(worst) < 0)) worst = t.pnl();
        }
        BigDecimal winRate = trades.isEmpty() ? null
                : BigDecimal.valueOf(wins * 100.0 / trades.size()).setScale(1, RoundingMode.HALF_UP);
        return new Summary(trades.size(), wins, lost, even, winRate, proceeds, cost, fees, gains, losses,
                gains.add(losses), st, lt, best, worst);
    }

    static List<Period> months(List<Trade> trades) {
        List<Period> out = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            final int month = m;
            List<Trade> in = trades.stream().filter(t -> t.closed().getMonthValue() == month).toList();
            BigDecimal g = sum(in.stream().filter(t -> t.pnl().signum() > 0).toList(), Trade::pnl);
            BigDecimal l = sum(in.stream().filter(t -> t.pnl().signum() < 0).toList(), Trade::pnl);
            out.add(new Period(m, in.size(), g, l, g.add(l)));
        }
        return out;
    }

    static List<SymbolTotal> bySymbol(List<Trade> trades) {
        Map<String, List<Trade>> grouped = new TreeMap<>();
        for (Trade t : trades) grouped.computeIfAbsent(t.symbol(), k -> new ArrayList<>()).add(t);
        List<SymbolTotal> out = new ArrayList<>();
        grouped.forEach((sym, list) -> {
            BigDecimal g = sum(list.stream().filter(t -> t.pnl().signum() > 0).toList(), Trade::pnl);
            BigDecimal l = sum(list.stream().filter(t -> t.pnl().signum() < 0).toList(), Trade::pnl);
            out.add(new SymbolTotal(sym, list.getFirst().company(), list.size(), g, l, g.add(l)));
        });
        out.sort(Comparator.comparing(SymbolTotal::net).reversed().thenComparing(SymbolTotal::symbol));
        return out;
    }

    private static BigDecimal sum(List<Trade> trades, java.util.function.Function<Trade, BigDecimal> f) {
        return trades.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal conv(BigDecimal usd, BigDecimal usdPerEur) {
        return usdPerEur == null ? usd : usd.divide(usdPerEur, 6, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static ZoneId zone(String id) {
        try {
            return ZoneId.of(id);
        } catch (Exception e) {
            return ZoneId.of("America/New_York");
        }
    }
}
