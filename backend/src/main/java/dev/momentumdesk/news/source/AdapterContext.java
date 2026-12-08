package dev.momentumdesk.news.source;

import dev.momentumdesk.market.SecDirectory;

import java.util.List;
import java.util.Optional;

/** What adapters may use while fetching. */
public interface AdapterContext {
    NewsHttp http();

    /** Already stored? Adapters use it to skip expensive page fetches for known items. */
    boolean known(String url);

    SecDirectory sec();

    /** Ticker for an SEC CIK, if the company is listed. */
    default Optional<String> tickerForCik(long cik) {
        return sec().byCik(cik).map(SecDirectory.Company::ticker);
    }

    /** Symbols currently leading the scanner (best first). */
    List<String> scannerSymbols();
}
