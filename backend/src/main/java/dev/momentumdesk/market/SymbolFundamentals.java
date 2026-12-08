package dev.momentumdesk.market;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;

/** source: FMP (real float), SEC / FINNHUB (shares outstanding) or null when the lookup failed. */
@MappedEntity("symbol_fundamentals")
public record SymbolFundamentals(
        @Id String symbol,
        @Nullable Long cik,
        @Nullable String companyName,
        @Nullable Long sharesOutstanding,
        @Nullable Long floatShares,
        @Nullable String source,
        Instant updatedAt) {

    /** Best available float estimate: real float, else shares outstanding. */
    public Long effectiveFloat() {
        return floatShares != null ? floatShares : sharesOutstanding;
    }
}
