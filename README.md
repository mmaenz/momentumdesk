# MomentumDesk

Self-hosted day-trading workstation for small-cap momentum stocks: market-wide scanners, news/filing catalysts,
realtime charts, bracket orders to Alpaca and Interactive Brokers, price alerts and a trade journal.

- **Backend:** Java 21, Micronaut 5 (Netty, Micronaut Data JDBC, Security JWT, Serde), compiled to a
  **GraalVM native image**; PostgreSQL + Flyway
- **Frontend:** SvelteKit 2 / Svelte 5 (static SPA), self-drawn canvas charts (no chart library)
- **Ingress:** nginx (serves the UI, proxies `/api` and `/ws`, rate-limits login)
- **Runtime:** Docker Compose

> Not financial advice. Scanner "recommendations" are mechanical filters, not predictions. Accounts are paper by
> default; live orders need an explicit opt-in per user.

## Quick start

Requirements: Docker with Compose v2 (Docker Desktop on macOS / Windows).

One line (macOS / Linux): downloads the code to `~/momentumdesk` and runs the setup below; run again to update
(keeps `.env`, `secrets/` and the database, rebuilds the containers):

```sh
curl -fsSL https://raw.githubusercontent.com/mmaenz/momentumdesk/main/install.sh | sh
# other folder:  curl -fsSL …/install.sh | MOMENTUMDESK_DIR=/opt/momentumdesk sh
```

Windows (PowerShell; installs to `%USERPROFILE%\momentumdesk`, same update behaviour):

```powershell
irm https://raw.githubusercontent.com/mmaenz/momentumdesk/main/install.ps1 | iex
# other folder:  $env:MOMENTUMDESK_DIR = 'D:\momentumdesk'; irm …/install.ps1 | iex
```

From a downloaded copy:

```sh
./setup.sh                      # macOS / Linux
setup.cmd                       # Windows (cmd or PowerShell; runs setup.ps1)
```

The setup script:

1. creates `.env` with random secrets (database password, JWT secret) and the Docker secret files
   `secrets/credentials_key` (master key) and `secrets/gateway_manager_token`; an old `CREDENTIALS_KEY` in `.env`
   is moved into the file,
2. asks for the **web port** (default 4217) and the administrator's **name, login name, email and password**,
3. asks for API keys, all optional (press Enter to skip): Alpaca key + secret (market data and a paper/live broker
   connection), FMP, Finnhub, the SEC contact email and an IBKR account ID,
4. asks which AI should rate news (Claude, ChatGPT, Gemini, Grok, Qwen, OpenRouter, Hugging Face, Brave AI, a local OpenAI-compatible server, Amazon
   Comprehend, or none; more services can be added later and are used in turn), with its API key, model and (local only) server URL, or for Comprehend the AWS access key ID, secret and region,
5. builds the images, creates the administrator and starts everything on http://localhost:4217.

Until the administrator exists, the web UI shows **Access denied** and offers no sign-in, and the API rejects login
and registration. There is no sign-up: accounts are managed only with the setup script, from the computer running
the stack. Running it again on an instance that already has users opens a menu instead of the setup:

```sh
./setup.sh users                # or setup.cmd users: list, add, reset password, change email, delete
./setup.sh port [4300]          # or setup.cmd port [4300]: change the web port, restarts the web server
```

New users and password resets get a random 24-character password (letters, digits and `? ! - _ * =`), shown once.
These users must choose their own password at the first sign-in before they can use anything; a reset also signs
them out everywhere. The last administrator cannot be deleted.

> **Password reset deletes broker API keys.** Broker keys are encrypted with a key that only the user's own password
> unlocks. Changing your own password keeps them; an administrator **reset** cannot, so the user's stored broker
> keys are deleted. The setup script warns before the reset, and the user is told on the password page and with a
> banner (until confirmed) to enter them again under Profile → Broker connections.

API keys can be added, changed or removed later: **Settings → API keys** (admin only, instance-wide: market data,
float, SEC) and **Profile → Broker connections** (per user: Alpaca / IBKR trading accounts). Key changes take effect
immediately; the market-data stream reconnects on its own. Secrets are stored AES-256-GCM encrypted; broker keys
additionally with the user's password-protected key, so the server can use them only while the user is signed in with
a window open. API key variables in `.env` still work, but only as fallbacks when nothing is stored.

Further users are added with `./setup.sh users` (Windows: `setup.cmd users`); there is no self-registration.

IBKR (optional): add an *Interactive Brokers* connection with your account ID (e.g. `DU1234567`) under Profile.
Every user then gets an **own IBKR gateway container** while signed in: it starts at sign-in and stops at sign-out
or a few minutes after the last app window closed. Click **Log in to IBKR** next to the broker switch on the
dashboard: it opens your gateway's IBKR login page (password + 2FA) on `https://<host>:4218` (self-signed
certificate, accept it once). The gateway-manager service, the only one with Docker access, starts and stops the
containers. Details: [docs/operations.md](docs/operations.md#ibkr-gateways-one-per-user).

## Features

| Area | What it does |
|---|---|
| Scanners | Five pillars (price range, % change, relative volume, float, news), Top gainers, Gap scanner, High of day, Running up (5-min), Low float, News movers. Each row shows which criteria it meets; a row that meets all five is highlighted. A sound plays when a new symbol appears. |
| Criteria | Per user: price range (default **$2–$20**), max float (20M), min rel. volume (5x), min change (10%), min volume, require news |
| Broker toggle | dashboard switch between your Alpaca and IBKR accounts (the first one added is the default); chart bars, quotes, tape and orders all come from the selected broker's market |
| Charts | 1m/5m/15m/1h/1D candles (wheel zoom, drag pan, double-click fit), volume, EMA 9/20, session VWAP, Bollinger Bands (20, 2), MACD (12, 26, 9) panel, live updates from trades/bars, entry/stop/target lines from the order ticket; times are New York time, with a New York clock, session status and countdown next to the chart |
| Catalysts | 12 news adapters: press-release wires, SEC filings, Nasdaq/NYSE trading halts, Benzinga, Yahoo Finance and the Alpaca news API, with tickers extracted automatically (see [News sources](#news-sources)) |
| AI news rating | Each user adds one or more AI services (Claude, ChatGPT, Gemini, Grok, Qwen, OpenRouter, Hugging Face, Brave AI, a local model, Amazon Comprehend), rotated item by item to stay within free-plan limits; every tagged item is read and scored 1 (very negative) to 5 (very positive) with the catalyst type and a one-line summary. Badges on the news feed and in the scanner's catalyst column; filter by rating |
| Orders | Limit/market entries with **stop loss** and **take profit** (bracket, or OTO when only one is set), risk-based position sizing, flatten, cancel, DAY/GTC, pre/after-hours. Optional hotkeys: Shift+B, Shift+S, Shift+F |
| Brokers | Alpaca (paper + live, REST v2) and IBKR (Client Portal Web API, parent/child bracket, auto-answers confirmation prompts) |
| Tape | Time & sales for the selected symbol |
| Alerts | Price above/below, checked against each streamed trade; shown as a toast and a sound |
| Discord | Positive news posted to one channel of your Discord server (e.g. #news) via a webhook; admin, instance-wide, with score, age and price filters |
| Menus | Click your name (top right) for **Profile** (your own settings, broker connections, AI services), **Settings** (admins: API keys, AI rotation, price recording, Discord) and **Sign out** |
| Journal | Trades with setup tags, notes and fees; win rate, profit factor, avg win/loss, equity curve chart; one-click import of the full Alpaca execution history (FIFO round trips, safe to repeat) |
| Tax export | Per calendar year: every closed trade with date, time, symbol, company name, quantity, prices, cost basis, proceeds, fees and profit/loss, plus totals, short/long-term split, monthly and per-symbol results. As a print-ready **PDF** or **plain CSV** (trades and summary), in USD or in EUR converted at the ECB reference rate of each trade date |
| Account | Admin created by the setup script, sign-in with login name or email (JWT), users managed only via the setup script (forced password change on first sign-in), profile, password change, time zone, API key management; passwords hashed with PBKDF2-SHA256, keys encrypted with AES-256-GCM (broker keys with a per-user key unlocked by the password) |

## Tax report and export

Journal → *Tax report & export*: pick the year and currency, then download

| File | Content |
|---|---|
| `momentumdesk-tax-report-2026-usd.pdf` | A4 landscape. Summary page (net result, gains, losses, win rate, fees, short/long-term, monthly chart and table), every trade, results by symbol |
| `momentumdesk-trades-2026-usd.csv` | One row per closed trade: `trade_no, symbol, company, side, quantity, open_date, open_time, close_date, close_time, timezone, entry_price_usd, exit_price_usd, currency, cost_basis, proceeds, fees, profit_loss, result, holding_days, term, usd_per_eur_open, usd_per_eur_close, source` |
| `momentumdesk-tax-summary-2026-usd.csv` | `section, label, trades, gains, losses, net, currency`: totals, short/long-term, monthly and per-symbol rows |

CSV files use `;` as the separator (opens directly in German Excel; cells containing `;` or quotes are quoted); decimal comma in EUR exports (`12,50`), decimal point in USD exports (`12.50`), ISO dates, UTF-8 without BOM.

Rules: a trade belongs to the year it was **closed**, in your profile time zone. For a long trade, cost = shares × entry
and proceeds = shares × exit; for a short sale, proceeds come from the opening sale and cost from the buy-back.
P&L = proceeds − cost − fees. EUR reports convert each leg at the ECB euro reference rate of its own date (cost at the
purchase date, proceeds at the sale date), the method used for German returns. Open positions, wash sales and loss
carry-forwards are not included, and the report is not tax advice: check it against your broker's official
statement (1099-B, Jahressteuerbescheinigung).

Trades come from the journal. *Import from Alpaca* fills it with your complete Alpaca execution history; IBKR's API
only returns the last 7 days, so add IBKR trades by hand.

## News sources

Each source is an adapter (`backend/src/main/java/dev/momentumdesk/news/source`) with its own poll interval. Admins can
switch sources on and off and poll one immediately under **News → Sources**; everyone sees their status there.

| Source | What | Tickers from | Every |
|---|---|---|---|
| PR Newswire | all US releases (RSS) | the release page, read for each new item: "(NASDAQ: XYZ)" | 60 s |
| StockTitan | GlobeNewswire, ACCESS Newswire, Business Wire, Newsfile and others, latest 100 | the link (`/news/XYZ/…`) | 60 s |
| Cision Canada (CNW) | Canadian releases, many cross-listed | the release page | 90 s |
| TheNewswire | Canadian small caps | "(OTCQB: XXXXF)" in the text, US venues only | 2 min |
| Newswire.com, PRWeb | smaller wires, mostly private companies | text mentions | 3 / 5 min |
| Benzinga | headlines (public RSS) | article markup | 60 s |
| Alpaca news | Benzinga newsroom feed, live stream + API backfill (needs the Alpaca key) | provider tags | live (45 s if the stream is refused) |
| SEC EDGAR | 8-K, 6-K, and the dilution forms 424B4, 424B5, S-1 | filer CIK → SEC ticker list | 60 s |
| Nasdaq / NYSE halts | halts incl. LULD pauses, reason and resumption time (one item per halt across both) | the feed | 30 / 45 s |
| Yahoo Finance | headlines for the top 10 scanner symbols, kept only if the symbol is mentioned | the query | 2 min |

Not available as free feeds: Business Wire switched off its public RSS, GlobeNewswire answers automated readers with
403, the FDA feed redirects automated readers to an abuse-detection page, and ACCESS Newswire and Newsfile publish
no usable feed. FDA decisions on listed companies still arrive as the companies' own press releases. Their releases still arrive via StockTitan and Alpaca.
Requests use a neutral `User-Agent` without personal data, except SEC EDGAR, which requires the contact email entered
at setup. Release text (max. 6,000 characters) is stored with the item so the AI can read more than the headline.

## AI news rating

Profile → **AI news rating**. Each user adds their own AI services and keys:

| Provider | Default model | Notes |
|---|---|---|
| Claude (Anthropic) | `claude-opus-5-5` | official Anthropic Java SDK, structured JSON output, low effort. `claude-haiku-5-5` costs a fraction for high volumes. Refused items are retried server-side on Anthropic's recommended fallback model (`fallbacks: "default"`, Opus models) |
| ChatGPT (OpenAI) | `gpt-5-mini` | Chat Completions with a strict JSON schema |
| Grok (xAI) | `grok-4.3` (`grok-4.7` most capable) | OpenAI-compatible API at `api.x.ai` with a strict JSON schema; billed from prepaid credit |
| Qwen (Alibaba Cloud) | `qwen-plus` (`qwen-flash` cheaper) | Model Studio, international region (Singapore). New accounts get a free quota per model (typically 1 M tokens, time-limited); turn on *Free quota only* in Model Studio to never be billed. JSON mode |
| OpenRouter | `openai/gpt-5-mini` | one key and one prepaid balance for models of many labs (OpenAI, Anthropic, Google, DeepSeek, Meta …), OpenAI-compatible. Models with structured outputs get the JSON schema, the others the instruction. `:free` models cost nothing but are limited per day; a used-up limit pauses the service until 00:00 UTC, no credit (402) until you top up |
| Hugging Face | `openai/gpt-oss-20b` | Inference Providers: one token, many open models served by partners. Free accounts get about **$0.10 per month** (PRO $2 + pay-as-you-go), so it is a small extra, not a main service. JSON by instruction |
| Gemini (Google) | `auto`: newest stable Flash model your key can use (Google has no default model; a fixed name like `gemini-3.5-flash-lite` also works) | `generateContent` with a response schema |
| Brave AI | `brave` (`brave-pro` for deeper research) | the AI behind Brave Search, via the official [Answers API](https://api-dashboard.search.brave.com) (`/res/v1/chat/completions`). Needs a key with the **Answers plan**; every rating runs one web search, billed by Brave. The API takes a single message and no response schema, so the format is requested in the prompt; an answer that doesn't parse is handed to your next service |
| Amazon Comprehend | `DetectSentiment` | AWS SDK v2, signed with an access key ID + secret in the chosen region. Sentiment only: score from positive − negative confidence (≥ 0.6 → 5, ≥ 0.2 → 4, ≤ −0.2 → 2, ≤ −0.6 → 1, mixed → 3); catalyst from keywords; offerings, reverse splits and delisting notices capped at 2 however positive the wording. No summary. Use an IAM user limited to `comprehend:DetectSentiment` |
| Local AI | `llama3.1:8b` | any OpenAI-compatible server: Ollama, LM Studio, llama.cpp, vLLM. Default URL `http://host.docker.internal:11434/v1` (Ollama on the Docker host; start it with `OLLAMA_HOST=0.0.0.0`). Admin only, because the server connects to the URL you enter |

### Several AI services and rotation

You can add up to 12 AI services (any mix, e.g. three free Gemini keys plus Claude), switch each on or off, put them
in order, test them and give each its own **daily limit** (e.g. the free-tier quota of that key).

**Share with other users** (tickbox per service, on by default): other users' rating runs may use the service too.
Your key pays for those ratings, and the service's own limit and your daily limit still apply. Everyone sees, under
*Shared by other users*, who shares which service (name and AI, never the key). A service you don't share is used only
for news in your own scope.

**Rotation** (admin, Settings → AI news rating, for the whole instance): **fair rotation** (default) spreads the items
over all usable services, yours and the shared ones, the next one with every item, weighted by how much of each one's
quota is left, so all services and all users who share are used evenly. **Failover** takes a user's own services first
and the shared ones only when those fail, are paused or reach a limit.

**Usage per service** (bar under each service; checked with every answer and every 10 minutes):

* from your own limit, **per day or per month** (the free plan's quota of that key),
* from what the provider reports: Brave sends its monthly quota and what is left with every answer; Gemini names its
  daily free-tier limit when it is reached, which is then counted against the ratings of the day,
* from quota and credit errors: OpenAI `insufficient_quota`, Anthropic "credit balance is too low", HTTP 402,
  Hugging Face's monthly credits, Alibaba's free quota (`FreeTierOnly`), xAI without credits,
* from the account's **costs** (Claude, ChatGPT, Grok), if you add the account's admin key (below).

From **80 %** a service turns **yellow** and gets far fewer items (its share drops steeply); at **100 %** or after a
quota error it turns **red** and is left out until the quota resets (Gemini: midnight Pacific time; monthly quotas:
their reset date) or, for used-up credit, until it is checked again after 6 hours. Switching a service off and on, or
a successful *Test*, makes it usable at once.

**Cost tracking** (optional, per service: Claude, ChatGPT, Grok). A normal API key can't read what the account has
spent at any of these providers; only an **admin key** can (Claude: Console → Settings → Admin keys, organization
admins; OpenAI: Organization settings → Admin keys, organization owners; xAI: a management key). Enter it together
with a **monthly budget in USD** when adding or editing the service. The app then reads the account's costs every 30
minutes (and on *Check costs*) and shows them as usage: yellow from 80 % of the budget, left out at 100 % until next
month. For Grok it also reads the **prepaid credit left**; without a budget the bar is spent ÷ (spent + credit left),
and a team without credit is left out. Notes: the whole account is counted, not only this app; Claude's cost data
arrives about 4 hours late; an admin key can manage the whole account, so it is stored encrypted and used only for
this. Claude Code's `/usage` shows the limits of a Claude *subscription*, which the API has no equivalent of.
Gemini, Qwen, OpenRouter and Hugging Face have no cost API for keys: they are tracked by their errors and your own limit.

**A finance-specific model?** Finance-tuned open models (e.g. Fin-R1) are not served by any Hugging Face inference
provider at the moment, so they can't be used through the Hugging Face service. They can run locally: e.g. a GGUF
build of Fin-R1 in LM Studio or Ollama, added as *Local AI*. The rating prompt already asks for a trader's view of
the item (catalyst, dilution, short-term price effect), which general models handle well.

**Ratings are always shared**: every press release is analysed **once**, by whichever usable service gets to it, and
everyone sees that rating (badge tooltip: "Shared rating"). A daily limit counts what your services rated, also for
others. *↻ my AI* on a shared rating rates the item with your own services; that result is shown only to you.

**Choosing a model**: *Check available models* asks the provider which models your key can use (Claude via the
Models API, ChatGPT, Gemini, Grok, Qwen, OpenRouter and Hugging Face via their model lists; Brave has exactly `brave` and `brave-pro`; Comprehend has no
models; local servers are not asked). Pick one from the list or enter any model ID.

Either way, a service that fails is skipped automatically and the next one rates the item: rate limit (HTTP 429) →
paused 2 min, bad key / configuration → 30 min, other errors (service down) → 5 min; a service at its own daily
limit is skipped until the next UTC day. The panel shows per service: active / paused until / limit reached, ratings
today, and the last error. If a service can't handle one particular item (refusal, unreadable answer), the next
service tries that item; only when all fail is it stored as "not rateable". The total **daily limit** over all
services (default 200) still applies.

A background job rates new ticker-tagged items from the last 12 hours, newest first, up to the user's **daily limit**
(default 200), either for all tagged news or only for the watchlist and scanner leaders. The same press release
from several sources (wire service, Benzinga, StockTitan…) is stored once and therefore rated once. Halts are not rated. Each
answer is validated (score 1–5, catalyst category, summary of at most 280 characters); the item text is passed as
untrusted data, and the model is told to ignore instructions inside it. Bad keys or quota errors pause only that
service (see above) instead of retrying in a loop. *AI rate* on an item rates it immediately; *Test* next to a
service rates a built-in sample with it without storing anything.

Language models judge market impact (an offering is negative even when announced cheerfully); Comprehend only
measures tone, which is why the keyword rules above exist. Costs are billed by the provider to the key's owner. As a rough guide, one rating sends about 1,000–2,500 input
tokens (with release text) and receives about 100 output tokens. Comprehend bills per 100 characters (minimum 300)
of up to ~4,900 bytes sent per item.

## How the scanner works

Every `SCANNER_INTERVAL` (default `15s`):

1. Universe = Alpaca *top movers* (50) + *most actives* (100), common-stock tickers only.
2. Snapshots give the last price, previous close, today's open/high/low and volume.
3. Relative volume = today's volume ÷ 30-session average daily volume (cached per day).
4. Float: FMP free float if an FMP key is configured; otherwise SEC XBRL *shares outstanding*; then Finnhub.
   The source is shown in the Float column tooltip.
5. Catalyst = newest tagged news item or filing in the last 24 h.
6. 5-minute change comes from 1-minute bars plus the live stream.
7. Score = capped mix of % change, relative volume, small float, news and 5-minute momentum.

Each user's criteria are applied to this list on request, and browsers get a WebSocket ping on every refresh.

## Free data: what to expect

| Source | Limitation |
|---|---|
| Alpaca free (`iex`) | Realtime, but snapshot volume only counts IEX trades (a few % of the consolidated tape). Most-actives volume is consolidated and is used where available. `ALPACA_SNAPSHOT_FEED=delayed_sip` gives full volume 15 min late. The paid SIP plan gives everything realtime (`sip` and `/v2/sip` stream). |
| Realtime stream | 30 symbols on the free plan, in priority order: price alerts → charts users have open → scanner leaders. One connection per Alpaca account. |
| Float | SEC shares outstanding is higher than the true float (it includes insider/restricted shares). Add a free FMP key for real float numbers. |
| Level 2 / full tape | Not available from free sources. |
| Holidays | The session clock knows weekends and hours, not exchange holidays. |

## Architecture

```
browser ──► nginx (ingress :4217) ──► /api, /ws ──► Micronaut (native, :8080 internal) ──► PostgreSQL
                │                                     ├─► Alpaca market data REST + WebSocket
                └─ static Svelte UI                   ├─► SEC EDGAR / newswire RSS / halts / FMP / Finnhub
                                                      ├─► Claude / OpenAI / Gemini / Grok / Qwen / OpenRouter / HF / Brave / Comprehend / local (per user)
                                                      ├─► Alpaca Trading API
                                                      └─► IBKR gateway per user ◄── gateway-manager (Docker socket)
```

Backend packages (`backend/src/main/java/dev/momentumdesk`):
`auth` (JWT via micronaut-security, per-user broker-key keys, session presence), `system` (API key store, setup command), `ai` (news rating providers), `realtime` (WebSocket hub), `profile`, `broker` (connectors, order validation,
encryption), `market` (data client, stream, fundamentals), `scanner`, `news`, `alerts`, `journal`, `watchlist`.

Built for native images: Micronaut resolves beans, JSON (de)serialisers and SQL at compile time, so nothing relies on
runtime reflection. Entities are Java records mapped with Micronaut Data JDBC. Outbound HTTP, the Alpaca stream and
the RSS/Atom parser use only the JDK (`java.net.http`, DOM). The Anthropic SDK ships its own native-image metadata.

Realtime protocol on `/ws` (plain WebSocket, JSON):

```
client → {"type":"auth","token":"<jwt>"}            server → {"dest":"/system","body":{"type":"authenticated"}}
client → {"type":"subscribe","dest":"/topic/news"}  server → {"dest":"/topic/news","body":{...}}
```

Destinations: `/topic/scanner`, `/topic/news`, `/topic/trades/{SYM}`, `/topic/bars/{SYM}`, `/user/queue/alerts`,
`/user/queue/news-ratings` (the `/user/…` ones only reach the logged-in owner).

## Development

Locally the backend needs JDK 25 and Maven 3.9+ (e.g. `brew install maven`); the Docker build downloads its own
Maven, so the repository contains no Maven wrapper.

```sh
docker compose up -d db                       # add ports: ["5432:5432"] under db first
cd backend && set -a && . ../.env && set +a && \
  DB_URL=jdbc:postgresql://localhost:5432/momentum DB_PASSWORD=$POSTGRES_PASSWORD mvn mn:run
cd frontend && npm install && npm run dev     # http://localhost:5173, proxies /api and /ws to :8080
```

Builds:

| Command | Result |
|---|---|
| `mvn package` | JVM fat jar `target/momentum-desk.jar` |
| `mvn package -Dpackaging=native-image` | native binary `target/momentum-desk` (needs a local GraalVM) |
| `docker build -t momentumdesk-backend:native backend` | release build (default): GraalVM native image inside Docker, no local GraalVM needed |
| `docker build --target jvm -t momentumdesk-backend:jvm backend` | test build: the jar on a Temurin 25 JRE (Alpine), much faster to build |
| `docker compose build backend` / `BACKEND_BUILD=jvm docker compose build backend` | the same through compose |

`backend/Dockerfile` has two targets: `native` (release, the default and last stage; several minutes and ~6 GB RAM to
build, then starts instantly with less memory) and `jvm` (test; builds much faster). With compose, `BACKEND_BUILD`
picks the target: set it in `.env` to keep a choice, or prefix one command with it. The images are tagged
`momentumdesk-backend:native` and `:jvm`; switching is just a rebuild, the database is untouched.

Tests: `cd backend && mvn test` · type check: `cd frontend && npm run check`.

## Security notes

- Put TLS in front for anything beyond localhost: a TLS-terminating proxy, or a `listen 443 ssl` block in `nginx/nginx.conf`.
- The master key (`secrets/credentials_key`, a Docker secret file, not an environment variable) encrypts API and AI
  keys and the users' wrapped broker-key keys; every value carries a key id and is bound to its row. Back it up with
  the database; rotation is described in docs/operations.md.
- Broker API keys need the user's password as well: a stolen database, backup or server alone does not reveal them.
  An administrator password reset deletes them (the user is told to enter them again).
- Only the gateway-manager container can use Docker; it accepts nothing but "start/stop the IBKR gateway of user N".
- The setup command (`momentum-desk setup`) reads its answers from stdin, so passwords never appear in a process list
  or shell history. It refuses to run once any user exists.
- Live orders need both a non-paper broker connection and *Allow live orders* in the profile, and the UI asks for
  confirmation on every live order.
