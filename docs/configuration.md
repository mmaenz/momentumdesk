# Configuration

Settings live in three places. Rule of thumb: **infrastructure in `.env`**, **instance-wide keys in the admin UI**,
**personal preferences in the profile**.

| Where | What | Changed by |
|---|---|---|
| `.env` | secrets, ports, feed choices, fallbacks | editing the file + `docker compose up -d` |
| `system_settings` table | instance API keys (encrypted), disabled news sources | admin: Settings → API keys, News → Sources |
| per-user tables | scanner criteria, currency, trading defaults, broker connections, AI provider | each user: Profile |

## `.env` and `secrets/`

Created by `setup.sh` from `.env.example`. Keep it private (mode 600) and back it up. The master key and the gateway
manager token are **not** in `.env`: they are Docker secret files in `secrets/` (folder mode 700), mounted at
`/run/secrets/…`, so they do not show up in `docker inspect`. Back up `secrets/credentials_key` together with the
database.

| Variable | Default | Meaning |
|---|---|---|
| `POSTGRES_PASSWORD` | generated | database password |
| `POSTGRES_USER`, `POSTGRES_DB` | `momentum` | database user and name (compose defaults) |
| `JWT_SECRET` | generated | signs sign-in tokens (≥ 32 chars). Changing it signs everybody out |
| `CREDENTIALS_KEY` | empty | **no longer used for new installs**: the master key is the Docker secret file `secrets/credentials_key` (`CREDENTIALS_KEY_FILE`). An old value here is moved to the file by `./setup.sh` |
| `CREDENTIALS_KEY_PREVIOUS_FILE` / `CREDENTIALS_KEY_PREVIOUS` | empty | old master key during a rotation (operations.md → Rotating the master key) |
| `SESSION_IDLE_GRACE` | `3m` | no app window open for this long = signed out: broker keys locked, IBKR gateway stopped |
| `JWT_TTL_SECONDS` | `43200` | sign-in lifetime (12 h) |
| `BRAVE_BASE_URL` | empty | optional Brave Answers API base (proxy / tests) |
| `OPENAI_BASE_URL` | empty | optional OpenAI API base (`…/v1`; proxy / tests); also used for the Costs API |
| `XAI_BASE_URL` / `XAI_MANAGEMENT_URL` | empty | optional xAI inference (`…/v1`) / Management API base |
| `HUGGINGFACE_BASE_URL` | empty | optional Hugging Face router base (default `https://router.huggingface.co/v1`) |
| `OPENROUTER_BASE_URL` | empty | optional OpenRouter base (default `https://openrouter.ai/api/v1`) |
| `QWEN_BASE_URL` | empty | Alibaba Model Studio endpoint; default international (Singapore), the region with the free quota. Beijing: `https://dashscope.aliyuncs.com/compatible-mode/v1` |
| `HTTP_PORT` | `4217` | browser port of nginx; change with `./setup.sh port` / `setup.cmd port` |
| `HTTP_BIND` | `127.0.0.1` | interface nginx listens on: only this computer; `0.0.0.0` = your whole network (plain HTTP, see operations.md) |
| `ALPACA_SNAPSHOT_FEED` | `iex` | `iex` (free realtime, IEX volume only), `delayed_sip` (free, 15 min late, full volume), `sip` (paid) |
| `ALPACA_HISTORY_FEED` | `sip` | daily bars for average volume (free plans may use SIP older than 15 min) |
| `ALPACA_STREAM_URL` | `wss://stream.data.alpaca.markets/v2/iex` | realtime stream; `/v2/sip` with a paid plan |
| `PRICE_RECORDER_ENABLED` | `true` | record prices after press releases rated neutral or better |
| `PRICE_RECORDER_TIMEFRAME` | `5Min` | default timeframe of the stored bars (`1Min`, `5Min`, `15Min`); an admin's choice under Settings → Price recording wins |
| `PRICE_RECORDER_RETENTION_HOURS` | `100` | default expiry of stored bars (1–720 h; deleted by a database trigger and hourly); an admin's choice wins |
| `PRICE_RECORDER_HOURS` | `96` | how long after the release prices are recorded (for everyone, viewed or not) |
| `PRICE_RECORDER_MINUTES_BEFORE` | `120` | and from how long before it |
| `NEWS_MAX_AGE_HOURS` | `72` | news older than this (hours, by publication time) is not stored, is deleted, and is never rated by the AI |
| `AI_RATING_BACKLOG_HOURS` | `12` | unrated news up to this age (hours) is still rated automatically, newest first (at most `NEWS_MAX_AGE_HOURS`) |
| `ALPACA_NEWS_STREAM_URL` | `wss://stream.data.alpaca.markets/v1beta1/news` | Alpaca live news stream |
| `ALPACA_STREAM_SYMBOL_LIMIT` | `30` | symbols streamed at once (free plan limit) |
| `ALPACA_DATA_URL` | `https://data.alpaca.markets` | market-data REST base |
| `SCANNER_INTERVAL` | `15s` | scanner refresh |
| `SCANNER_CANDIDATE_LIMIT` | `100` | universe size per scan |
| `IBKR_LOGIN_PORT` | `4218` | HTTPS port of the IBKR login page of each user's own gateway (listens on `HTTP_BIND`) |
| `IBKR_LOGIN_HOSTS` | empty | extra names / IPs for the self-signed login certificate, e.g. `nas.local 192.168.1.20` (first start only) |
| `IBKR_GATEWAY_MEMORY_MB` | `384` | memory limit per user gateway container (its JVM heap is capped at 128 MB) |
| `BACKEND_MEMORY` | `512m` | container memory limit of the backend (heap: 160 MB native, 192 MB jvm) |
| `DB_MEMORY` | `256m` | container memory limit of PostgreSQL |
| `DB_POOL_SIZE` | `5` | backend database connections (PostgreSQL allows 20) |
| `IBKR_GATEWAY_MANAGER_URL` | `http://gateway-manager:8090` (compose) | per-user gateways on; empty = everyone shares `IBKR_GATEWAY_URL` |
| `IBKR_GATEWAY_URL` | `https://ibkr-gateway:5000/v1/api` | shared gateway, only when the manager is off |
| `IBKR_TRUST_SELF_SIGNED` | `true` | accept the gateway's self-signed certificate |
| `ANTHROPIC_BASE_URL` | empty | optional proxy/gateway for Claude requests |
| `COMPREHEND_ENDPOINT` | empty | optional Amazon Comprehend endpoint (e.g. VPC endpoint) |
| `ALPACA_DATA_KEY`, `ALPACA_DATA_SECRET`, `FMP_API_KEY`, `FINNHUB_API_KEY`, `SEC_USER_AGENT` | empty | **fallbacks only**: used when no key is stored in the admin UI |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | set by compose | JDBC connection (only needed for local development); `DB_PASSWORD` has no default, the backend does not start without it |

All backend settings are in `backend/src/main/resources/application.yml`; `${NAME:default}` there means "environment
variable `NAME`, otherwise `default`".

## Admin settings (UI)

**Settings → API keys** (admin only, instance-wide, stored AES-GCM encrypted in `system_settings`):

| Key | Used for |
|---|---|
| Alpaca data key + secret | market data, screener, realtime stream, Alpaca news. Free account at alpaca.markets |
| FMP API key | real free-float numbers (otherwise SEC shares outstanding) |
| Finnhub API key | shares-outstanding fallback |
| SEC contact (User-Agent) | SEC EDGAR requires `AppName contact@example.com` |

Changes apply immediately; the market stream reconnects by itself. **News → Sources**: enable/disable each news
adapter, poll one now.

## Per-user settings (Profile)

| Section | Settings |
|---|---|
| Profile | display name, time zone (journal and tax dates use it), password |
| Scanner criteria | price range (default 2–20 in your currency), max float (20M), min relative volume (5x), min change (10%), min volume, require news, sound alerts |
| Currency | **EUR (default)** or USD for every price and amount in the UI, journal and tax report (see below) |
| Trading | risk per trade, reward:risk, default stop distance (all in your currency), hotkeys, allow live orders |
| AI news rating | provider, model, key, server URL (local) or AWS key ID + region (Comprehend), scope, daily limit, auto-rate |
| Broker connections | Alpaca (paper/live keys, encrypted with your password-protected key) and IBKR (account ID; you log in on your own gateway) connections. Which one is used for market data, charts and orders is chosen with the broker switch on the dashboard (default: the first one added) |

### Currency

Exchanges quote US stocks in USD and brokers take orders in USD, so **all data is stored and sent in USD**. The
currency setting only changes what you see and type:

| Where | How it is converted |
|---|---|
| Prices, chart, tape, scanner, watchlist, positions, equity, order ticket amounts | latest ECB euro reference rate (refreshed hourly; shown in the top-bar badge) |
| Order ticket inputs | typed in your currency → converted to USD and rounded to the exchange tick; the ticket shows the exact USD prices before you send |
| Price range, risk per trade, stop distance | read in your currency, converted to USD when used |
| Price alerts | typed in your currency, stored in USD |
| Journal and tax report | each leg at the ECB rate of its own date (entry at the entry date, exit/P&L/fees at the exit date), the method used for German tax returns |

Switching currency does **not** convert the stored numbers of the price range, risk and stop distance; re-enter them
if needed (e.g. €1.85–€18.50 to match the classic $2–$20). If the ECB service is unreachable, the UI falls back to USD
and says so.
