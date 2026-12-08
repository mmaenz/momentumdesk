package dev.momentumdesk.news.source;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * One news source (newswire, regulator, exchange). Implementations are beans; NewsService polls each enabled adapter
 * at its own interval and stores new items (deduplicated by URL).
 */
public interface NewsAdapter {

    enum Kind { PRESS_RELEASE, NEWS, FILING, REGULATORY, HALT }

    /** An item as found by an adapter. body: plain release text (optional, used for AI comprehension). */
    record Draft(String title, String url, String summary, String body, List<String> symbols, Instant published, Kind kind) {
        public Draft {
            symbols = symbols == null ? List.of() : symbols;
        }
    }

    /** Stable id used in settings, e.g. "prnewswire". */
    String id();

    String name();

    /** One line for the UI: what it covers and how tickers are found. */
    String description();

    Duration interval();

    /** Why the adapter cannot run right now (e.g. missing API key), or null. */
    default String unavailableReason() {
        return null;
    }

    List<Draft> fetch(AdapterContext ctx) throws Exception;
}
