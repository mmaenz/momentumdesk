package dev.momentumdesk.broker;

import dev.momentumdesk.broker.BrokerModels.*;
import dev.momentumdesk.common.ApiException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Sanity checks and US tick-size rounding before an order reaches a broker. */
public final class OrderValidator {
    private OrderValidator() {}

    /** Prices >= $1 trade in cents, below $1 in 1/100 of a cent. */
    public static BigDecimal tick(BigDecimal price) {
        if (price == null) return null;
        int scale = price.compareTo(BigDecimal.ONE) >= 0 ? 2 : 4;
        return price.setScale(scale, RoundingMode.HALF_UP);
    }

    public static OrderRequest normalize(OrderRequest r) {
        if (r.symbol() == null || !r.symbol().trim().matches("[A-Za-z.]{1,10}")) throw ApiException.badRequest("Invalid symbol");
        if (r.qty() <= 0) throw ApiException.badRequest("Quantity must be positive");
        if (r.type() == OrderType.LIMIT && (r.limitPrice() == null || r.limitPrice().signum() <= 0)) {
            throw ApiException.badRequest("Limit orders need a positive limit price");
        }
        if (r.stopLoss() != null && r.stopLoss().signum() <= 0) throw ApiException.badRequest("Stop loss must be positive");
        if (r.takeProfit() != null && r.takeProfit().signum() <= 0) throw ApiException.badRequest("Take profit must be positive");

        BigDecimal limit = r.type() == OrderType.LIMIT ? tick(r.limitPrice()) : null;
        BigDecimal stop = tick(r.stopLoss());
        BigDecimal target = tick(r.takeProfit());

        boolean buy = r.side() == Side.BUY;
        if (stop != null && target != null && (buy ? stop.compareTo(target) >= 0 : stop.compareTo(target) <= 0)) {
            throw ApiException.badRequest(buy ? "For a long, stop loss must be below take profit"
                    : "For a short, stop loss must be above take profit");
        }
        if (limit != null && stop != null && (buy ? stop.compareTo(limit) >= 0 : stop.compareTo(limit) <= 0)) {
            throw ApiException.badRequest(buy ? "Stop loss must be below the entry price" : "Stop loss must be above the entry price");
        }
        if (limit != null && target != null && (buy ? target.compareTo(limit) <= 0 : target.compareTo(limit) >= 0)) {
            throw ApiException.badRequest(buy ? "Take profit must be above the entry price" : "Take profit must be below the entry price");
        }
        return new OrderRequest(r.symbol().trim().toUpperCase(), r.side(), r.qty(), r.type(), limit, stop, target,
                r.tif(), r.extendedHours());
    }
}
