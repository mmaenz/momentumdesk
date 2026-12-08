package dev.momentumdesk.system;

/** Instance-wide API keys, editable by admins in the UI. Environment variables act as fallbacks. */
public enum ApiKey {
    ALPACA_DATA_KEY("Alpaca API key ID (market data)", true),
    ALPACA_DATA_SECRET("Alpaca secret key (market data)", true),
    FMP_API_KEY("Financial Modeling Prep key (real float)", true),
    FINNHUB_API_KEY("Finnhub key (shares outstanding fallback)", true),
    SEC_USER_AGENT("SEC contact (User-Agent, e.g. \"MomentumDesk you@example.com\")", false);

    public final String label;
    public final boolean secret;

    ApiKey(String label, boolean secret) {
        this.label = label;
        this.secret = secret;
    }
}
