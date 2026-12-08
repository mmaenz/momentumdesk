package dev.momentumdesk.reports;

import dev.momentumdesk.market.SecDirectory;
import dev.momentumdesk.market.SymbolFundamentals;
import dev.momentumdesk.market.SymbolFundamentalsRepository;
import io.micronaut.context.BeanProvider;
import jakarta.inject.Singleton;

import java.util.Locale;
import java.util.Set;

/** Company name for a ticker: cached fundamentals (FMP / SEC), then the SEC ticker directory. */
@Singleton
public class CompanyNames {
    private static final Set<String> KEEP_UPPER = Set.of("INC", "LLC", "LP", "PLC", "NV", "SA", "AG", "SE", "LTD", "CO",
            "ETF", "ADR", "II", "III", "IV", "USA", "US", "REIT", "SPAC", "AB", "ASA", "BV", "DE", "TR", "NA");

    private final SymbolFundamentalsRepository fundamentals;
    private final BeanProvider<SecDirectory> sec;

    public CompanyNames(SymbolFundamentalsRepository fundamentals, BeanProvider<SecDirectory> sec) {
        this.fundamentals = fundamentals;
        this.sec = sec;
    }

    public String of(String symbol) {
        String name = fundamentals.findById(symbol).map(SymbolFundamentals::companyName).orElse(null);
        if ((name == null || name.isBlank()) && sec.isPresent()) {
            name = sec.get().byTicker(symbol).map(SecDirectory.Company::name).orElse(null);
        }
        return name == null ? "" : tidy(name);
    }

    /** SEC names are upper case ("ACME HOLDINGS INC /DE/"); make them readable. */
    static String tidy(String raw) {
        String n = raw.replaceAll("\\s*/[A-Z]{2,3}/?\\s*$", "").trim();
        if (!n.equals(n.toUpperCase(Locale.ROOT))) return n; // already mixed case
        StringBuilder sb = new StringBuilder();
        for (String w : n.split(" ")) {
            if (w.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            String bare = w.replaceAll("[.,]", "");
            if (KEEP_UPPER.contains(bare) || bare.length() <= 2 && !bare.matches("[A-Z][a-z]?") || w.matches(".*\\d.*")) {
                sb.append(bare.equals("INC") || bare.equals("CO") || bare.equals("LTD") ? cap(w) : w);
            } else {
                sb.append(cap(w));
            }
        }
        return sb.toString();
    }

    private static String cap(String w) {
        StringBuilder sb = new StringBuilder(w.length());
        boolean start = true;
        for (char c : w.toCharArray()) {
            sb.append(start ? Character.toUpperCase(c) : Character.toLowerCase(c));
            start = c == '-' || c == '&' || c == '\'' && sb.length() <= 2;
        }
        return sb.toString();
    }
}
