# Decisions (and why)

| Decision | Why |
|---|---|
| Micronaut + GraalVM native | fast start, small memory footprint for a self-hosted box; compile-time DI fits native |
| JDBC, not R2DBC | blocking JDBC on worker / virtual threads is simpler and as fast at this scale; R2DBC adds complexity without benefit here |
| No first-user-becomes-admin | an exposed fresh instance can't be taken over; admin is created on the server by `setup.sh` |
| USD everywhere internally | brokers and exchanges are USD; conversion only at display/input avoids rounding drift; tax uses per-date ECB rates |
| Default currency EUR | the owner reports taxes in Germany |
| Ports | backend 8080, internal only (not published); browser port of nginx 4217 (`HTTP_PORT`, ISO 4217 = currency codes) |
| UI bound to 127.0.0.1 | plain HTTP must not be reachable from the network by default |
| Hash-based CSP | JWT is in `localStorage`; CSP limits the damage of any XSS; hash computed per build, no `unsafe-inline` scripts |
| AI keys per user, dropped on provider change | costs stay with the user; one provider's key is never sent to another URL |
| Local AI URL and IBKR gateway URL admin-only | the server connects to these URLs (SSRF) |
| No circumvention of bot blocks (FDA, GlobeNewswire) | respect site operators; same releases arrive via StockTitan / Alpaca |
| Neutral User-Agent | no personal data to third parties (except SEC, which requires a contact) |
| Own small PDF writer | no AWT/fonts in the native image |
| Self-drawn canvas charts, no chart library | full control, no third-party (TradingView) code; data comes only from the selected broker's market |
| Broker switch on the dashboard, first broker added = default | one place decides where market data, charts and orders come from |
| One IBKR gateway per user, started on sign-in, stopped on sign-out / idle | IBKR sessions are personal; a shared gateway would let one user trade on another's session |
| Separate `gateway-manager` holds the Docker socket | the socket is root on the host; the backend (internet-facing parsing, many libraries) must never have it. The manager only knows "start/stop user N" |
| Stop after a grace period, not on window close | browsers do not reliably report closing; reloads must not end the IBKR session |
| IBKR login on its own HTTPS port with a cookie ticket | the gateway's pages need the root path; the app's JWT is not a cookie; the IBKR password must not travel over plain HTTP |
| No IBKR credentials stored | the gateway login (password + 2FA) is interactive; storing the password would gain nothing and add risk |
| Broker keys sealed with a per-user key unlocked by the password | a stolen database, backup or server alone does not reveal trading keys; the server uses them only while the user is signed in |
| Password change keeps broker keys, admin reset deletes them | the change knows the old password and can re-wrap; a reset cannot, so the user is warned (CLI, password page, banner) to re-enter them |
| AI and instance API keys stay on the master key | the scanner and the automatic AI rating run while nobody is signed in |
| No Vault | single-host home install: Vault's unseal key and token would live on the same host; versioned keys, AAD and Docker secrets give the useful parts without the operational burden |
| Master key as Docker secret file with key id in every value | not visible via `docker inspect`; rotation without losing data |
