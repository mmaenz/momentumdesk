# Architecture

Diagrams of the containers, components, call sequences and data flow: [diagrams.md](diagrams.md).

```mermaid
flowchart LR
  B[Browser<br/>Svelte SPA] -- HTTP /api, WebSocket /ws --> N[nginx ingress<br/>:4217]
  N -- static files --> B
  N --> A[Micronaut backend<br/>JVM or native image :8080]
  A --> P[(PostgreSQL 16)]
  A --> AL[Alpaca market data<br/>REST + WebSocket]
  A --> BR[Brokers<br/>Alpaca Trading API]
  A -- start/stop user N --> GM[gateway-manager<br/>Docker socket]
  GM -. creates .-> GW[IBKR gateway per user<br/>momentumdesk-ibkr-&lt;id&gt;]
  A --> GW
  N -- ":4218 HTTPS, cookie-checked" --> GW
  A --> NW[News sources<br/>RSS / Atom / CSV · SEC EDGAR]
  A --> AI[AI providers<br/>Claude · OpenAI · Gemini · Comprehend · local]
  A --> FX[ECB exchange rates]
  A --> FU[FMP · Finnhub · SEC XBRL]
```

* **Browser**: a static SvelteKit SPA. It loads data over REST and receives live updates over one WebSocket.
* **nginx**: serves the UI, proxies `/api` and `/ws` to the backend, rate-limits `/api/auth/` (10/min per IP,
  burst 5), caches immutable assets, sends a hash-based Content-Security-Policy. Listens on 127.0.0.1 by default.
* **Backend**: Java 21, Micronaut 5, compiled ahead-of-time to a GraalVM native binary (fast start, low memory).
  Blocking JDBC on worker threads; background work on virtual threads.
* **PostgreSQL**: the only state besides `.env`.

## Backend packages (`backend/src/main/java/dev/momentumdesk`)

| Package | Responsibility |
|---|---|
| `auth` | per-user broker-key keys (`UserKeys`), presence = open windows → lock keys / stop gateways (`SessionPresence`), users, PBKDF2 password hashing, login (login name or email) → JWT with token version, forced password change, `users` CLI command (setup.sh users) |
| `system` | API key store (`ApiKeyService`, encrypted, env fallback), admin endpoints, `SetupCommand` |
| `profile` | profile, per-user settings (criteria, currency, trading defaults) |
| `market` | per-broker market data (`BrokerMarketData` → Alpaca data API with the account's keys, or the IBKR gateway's history/snapshot endpoints) for charts and quotes; Alpaca data client (scanner, news), realtime stream (`MarketStreamService`; live news: `news/source/AlpacaNewsStream`), fundamentals/float, SEC ticker directory, market clock; `market.recorder`: prices after press releases (`PriceRecorder`, `PriceBarStore`, admin settings `RecorderSettings` / `RecorderController`) |
| `scanner` | builds the candidate list every interval; presets and per-user filtering |
| `news` | `NewsService` (runs adapters, stores, tags, pushes), feed parser, ticker extraction |
| `news.source` | one adapter per source (`NewsAdapter`, `RssAdapter` base) + `NewsHttp` |
| `ai` | per-user AI settings, provider clients, prompt/schema, rating sweep |
| `broker` | Alpaca and IBKR connectors, order validation, order log, master-key cipher (`CredentialCipher`), broker keys sealed with the user's key (`BrokerSecrets`), per-user IBKR gateways (`IbkrGateways`, `IbkrGatewayController`), IBKR session keep-alive |
| `alerts` | price alerts checked against streamed trades |
| `watchlist` | per-user watchlist |
| `journal` | trade journal, FIFO round-trip import from Alpaca fills, stats (converted to the user's currency) |
| `reports` | tax report (FIFO, ECB conversion), PDF writer, CSV export, ECB rates, FX endpoint |
| `realtime` | WebSocket hub and session handling |
| `common`, `config` | HTTP/JSON helpers, error handling, system status, typed config |

## Background jobs

| Job | Schedule | What it does |
|---|---|---|
| `SecDirectory` | at start, then daily | loads the SEC ticker ↔ CIK ↔ company list |
| `ScannerService` | every `SCANNER_INTERVAL` (15 s) | movers + most actives → snapshots → rel. volume, float, news, 5-min change → score; pushes `/topic/scanner` |
| `MarketStreamService` | on start and on key change | Alpaca WebSocket for up to 30 symbols (alerts → open charts → scanner leaders); pushes trades and bars |
| `NewsService.tick` | every 5 s | starts each enabled adapter whose own interval is due (in parallel) |
| `NewsService.purge` | every 15 min | deletes news older than 72 hours (`NEWS_MAX_AGE_HOURS`), with its ratings |
| `AiRatingService.sweep` | every 15 s | per user with auto-rate: up to 6 unrated tagged press releases, Alpaca news items and 8-K filings with a relevant Item, of stocks in the user's scanner price range ±10 % (`RatingPriceFilter`), newest first; 8-Ks with Item 3.01/3.02 are rated by rule without AI (`FilingRules`), from the last 12 h (`AI_RATING_BACKLOG_HOURS`), within the daily limit |
| `PriceRecorder.record` | every 60 s | bars in the admin's timeframe (default 5 min, `RecorderSettings`) of symbols with a press release or Alpaca news item rated 3+ (from 2 h before it for 96 h for every user, viewed or not (each news item has its own window in `recording_news`; a symbol is recorded while one of its items' windows runs); the feed marks such items ⏺ REC / recorded via `/topic/recordings`): SIP bars up to 16 min ago for all symbols in one request, IEX bars for the latest minutes; stored in `price_bars`; charts show them before the broker's bars on that timeframe and larger ones |
| `PriceRecorder.purge` | hourly | ends recordings older than the expiry (default 100 h: the 2 h before a release plus its 96 h, so a whole recording stays visible until it ends); together with expired bars, via the database function `expire_recorded_prices()`; a trigger on `price_bars` also deletes expired bars on every save. The expiry lives in `price_recorder_retention`, which `PriceRecorder` sets from the admin's setting at start and on change |
| `IbkrSessionKeeper` | every 55 s | keeps running IBKR gateway sessions alive |
| `SessionPresence.sweep` | every 30 s | users without an open window for `SESSION_IDLE_GRACE`: lock broker keys, stop their IBKR gateway |
| `CredentialRotation` | at start | re-encrypts secrets in the old format or under `CREDENTIALS_KEY_PREVIOUS` with the current master key |
| `AlertService` | per streamed trade | fires price alerts → `/user/queue/alerts` |

## Realtime

One WebSocket per browser at `/ws`, JSON frames:

```
client → {"type":"auth","token":"<jwt>"}              server → {"dest":"/system","body":{"type":"authenticated"}}
client → {"type":"subscribe","dest":"/topic/news"}    server → {"dest":"/topic/news","body":{…}}
client → {"type":"unsubscribe","dest":"/topic/news"}
```

| Destination | Content |
|---|---|
| `/topic/scanner` | "scan refreshed" ping (clients re-fetch with their own criteria) |
| `/topic/news` | each new news item |
| `/topic/recordings` | `{newsIds, state}`: news items whose price recording started (`RECORDING`) or ended (`RECORDED`) |
| `/topic/trades/{SYM}`, `/topic/bars/{SYM}` | live trades and 1-minute bars |
| `/user/queue/alerts` | the user's triggered price alerts |
| `/user/queue/news-ratings` | the user's new AI ratings |

`/user/…` destinations reach only the signed-in owner.

## Security model

* No user exists until `setup.sh` creates the administrator; before that the UI shows **Access denied** and login /
  return 403. There is no registration: accounts are created only by the setup script on the host.
* Tokens carry the user's `token_version` (`tv`); a password change or reset raises it, which ends all older
  sessions (checked per request, cached 5 s). `pwc` = must change password: until done, only the password change,
  `GET /api/profile` and `GET /api/system/status` are allowed.
* JWT bearer tokens (`micronaut-security-jwt`), roles `ADMIN` and `USER`.
* Passwords: PBKDF2-SHA256. Secrets: AES-256-GCM, format `v2.<key id>.<iv+ciphertext>`, each bound to its row by
  associated data (`system:<KEY>`, `ai:<user>:<provider>:api`, `broker:<user>:<account>:key`, `user-dek:<user>`), so a
  ciphertext moved to another row or user does not decrypt. The UI only ever sees a hint like `…abcd`.
* Master key (instance API keys, AI keys, wrapped user keys): Docker secret file `secrets/credentials_key`, not an
  environment variable. Rotation via `CREDENTIALS_KEY_PREVIOUS_FILE` (re-encrypted at startup).
* Broker API keys: sealed with a random per-user key, which is stored wrapped twice: with PBKDF2(password, own salt)
  and with the master key. It is unwrapped at sign-in and kept only in memory until sign-out or until no window has
  been open for `SESSION_IDLE_GRACE` (then API calls answer **423 Locked** and the UI asks to sign in again). A
  password change re-wraps it; an administrator reset cannot, deletes the user's broker keys and sets
  `credentials_notice`, which the UI shows until the user confirms it.
* IBKR: one gateway container per user (`momentumdesk-ibkr-<id>`, no published port). Only `gateway-manager` has the
  Docker socket; it accepts nothing but start/stop/list for a numeric user id with a bearer token, and builds every
  container from a fixed image with fixed limits. The IBKR login page is reachable only on the HTTPS login port,
  through nginx, with a signed HttpOnly cookie obtained via a one-time 60-second ticket; nginx asks the backend
  (`auth_request`) on every request which user's gateway to forward to.
* A stored AI key is dropped when the provider changes, so one provider's key is never sent to another.
* "Local AI" (custom URL) is admin-only because the server connects to whatever URL is entered.
* News and AI text is treated as untrusted data (prompt wraps it in `<item>` and tells the model to ignore
  instructions in it).
* Only http(s) news links are stored and rendered as links (no `javascript:` URLs from feeds).
* Login does the same password-hash work for unknown accounts, so timing does not reveal login names.
* Only admins may set a custom IBKR gateway URL (the server connects there); such a connection is not managed.
* CSP blocks injected scripts even if an escaping bug slipped in; the JWT lives in `localStorage`, so this matters.
* Live orders need a non-paper broker connection **and** "Allow live orders" in the profile, plus a confirmation per
  order.

## Frontend (`frontend/src`)

| Path | Purpose |
|---|---|
| `routes/+layout.svelte` | auth gate, Access-denied page, top bar (session, currency badge, connection), "broker keys deleted" notice, toasts |
| `routes/+page.svelte` | dashboard: scanner, chart, order ticket, tape, news, watchlist, alerts |
| `routes/trading`, `news`, `journal`, `profile`, `login`, `register` | pages |
| `lib/api.ts` | fetch wrapper with JWT and error parsing; authenticated downloads |
| `lib/stream.svelte.ts` | WebSocket client with resubscribe on reconnect |
| `lib/session.svelte.ts` | profile, settings and brokers after login; the globally selected broker (`brokerId`, default = first added) |
| `lib/quotes.svelte.ts` | shared 2 s quote polling per broker + symbol (chart and tape live updates) |
| `lib/chart/CandleChart.ts` | canvas candlestick chart (price, volume, overlays, MACD pane, crosshair, zoom/pan) |
| `lib/fx.svelte.ts` | display currency and ECB rate; `fromUsd` / `toUsd` |
| `lib/format.ts` | `price()` / `money()` (convert USD for display), `amount()` (already converted), time helpers |
| `lib/ratings.svelte.ts` | the user's AI ratings by news id |
| `lib/components/` | ScannerTable, PriceChart, OrderTicket, NewsFeed, RatingBadge, AiSettingsPanel, TaxExport, … |

**Currency rule in the UI:** values from the backend are USD unless the field says otherwise (`*Converted`,
`currency`). Convert only for display (`price`, `money`) and convert input back once (`toUsd`).

## Native image

For release builds (target `native` of `backend/Dockerfile`, the default) the backend is compiled with GraalVM
`native-image` inside Docker; test builds (target `jvm`) run the same jar on a small Temurin 25 JRE (Alpine). Micronaut generates bean
wiring, JSON (de)serialisers (`@Serdeable`) and SQL at compile time, so the app itself needs no reflection.
Third-party libraries must bring their own native metadata: the Anthropic Java SDK and AWS SDK v2 do. See
[development.md](development.md#native-image-rules).
