package dev.momentumdesk.reports;

import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Realised results of one calendar year (by closing date in the user's time zone).
 * Money fields are in {@link #currency}; entry/exit prices are always the original USD prices.
 * For a long trade cost = shares × entry and proceeds = shares × exit; for a short trade proceeds come from the
 * opening sale and cost from the closing purchase.
 */
@Serdeable
public record TaxReport(int year, String currency, String timezone, String owner, Instant generatedAt,
                        Summary summary, List<Period> months, List<SymbolTotal> symbols, List<Trade> trades,
                        int openTrades, String fxNote,
                        /** paper (simulated) trades are in the report; paperTrades: how many closed in the year (left out unless included) */
                        boolean paperIncluded, int paperTrades) {

    @Serdeable
    public record Trade(int no, String symbol, String company, String side, long qty,
                        LocalDateTime opened, LocalDateTime closed, BigDecimal entryPrice, BigDecimal exitPrice,
                        BigDecimal cost, BigDecimal proceeds, BigDecimal fees, BigDecimal pnl,
                        long holdingDays, String term, BigDecimal fxOpen, BigDecimal fxClose, String source) {}

    @Serdeable
    public record Summary(int trades, int wins, int losses, int breakeven, BigDecimal winRate,
                          BigDecimal proceeds, BigDecimal cost, BigDecimal fees,
                          BigDecimal gains, BigDecimal lossesTotal, BigDecimal net,
                          BigDecimal shortTermNet, BigDecimal longTermNet,
                          BigDecimal largestWin, BigDecimal largestLoss) {}

    /** month 1-12 */
    @Serdeable
    public record Period(int month, int trades, BigDecimal gains, BigDecimal losses, BigDecimal net) {}

    @Serdeable
    public record SymbolTotal(String symbol, String company, int trades, BigDecimal gains, BigDecimal losses, BigDecimal net) {}
}
