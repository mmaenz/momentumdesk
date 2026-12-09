# News sources and AI rating

## Pipeline

```
NewsAdapter.fetch()  →  Draft(title, url, summary, body?, symbols, published, kind)
   │                    (each adapter on its own interval, run in parallel on virtual threads)
   │   AlpacaNewsStream →  the same Drafts pushed live (NewsService.ingest), same checks below
   ▼
NewsService.save()   →  dedupe by URL and by headline (same release from several sources, see below)
   │                    · keep valid US tickers · store news_items · push /topic/news
   │                    · remember newest catalyst per symbol (scanner "news" pillar, 24 h)
   ▼
AiRatingService      →  per user: unrated tagged items (7 days, newest first, daily limit)
                        · fetch release text once if missing · next AI service in rotation
                          (failover to the others) → {score, catalyst, summary}
                        · store news_ratings · push /user/queue/news-ratings
```

Item kinds: `PRESS_RELEASE`, `NEWS`, `FILING`, `HALT`, `REGULATORY` (reserved). Halts are never AI-rated; the sweep
rates press releases, Alpaca news and 8-K filings only (see Sweep and limits).

**Duplicate releases** (`Duplicates`, `news_items.title_key`): aggregators such as StockTitan, Benzinga or Yahoo
repeat the wire services' releases under their own URLs. Before storing a press release or news item,
`NewsService` looks for an item with the same normalised headline (lower case, letters and digits only, so
capitalisation, quotes and punctuation don't matter) or a cut-off version of it (prefix of at least 50 characters),
published within 3 days, whose tickers don't contradict (one side may have none). Sources often disagree on the
tickers (OTC vs. home listing, or a wrong match), so a copy from **another source** within 24 hours also counts when
its tickers differ, if the headline has at least 30 characters (`Duplicates.sameStory`); the same source with other
tickers is another story (e.g. "X Adjusts Price Target on Y" for two banks). If found, the new copy is not
stored: its release text (if the first copy had none) and its tickers (only if they agree) are added to the first
copy. So every release is stored, pushed and AI-rated once: the AI only rates stored items, one rating per item.
Headlines shorter than 20 characters, filings and halts are not compared.

**Reworded copies** (`Duplicates.rewrite`): news services (Alpaca/Benzinga) also rewrite a company's release in their
own words ("Holley Performance Brands Amends Senior Secured Credit Agreement" for "Operational Execution and Debt
Reduction Enable Holley to Amend Credit Agreement, …"). An item counts as the same story as a stored one of
**another source** if one of the two is a news item (two releases of a company are compared by headline only), they
share a ticker, are at most 2 hours apart, and share at least 2 significant words, at least a quarter of the shorter
headline's. Significant: 4+ letters, no numbers, not a stop word ("announces", "reports", "shares", …), cut to 5
letters so word forms match ("amends"/"amend"), and not part of the company's name: the SEC's name for the ticker and
the first two words of each headline (headlines start with the company) are left out, so two different news items
of one company ("… Secures 9,000-Store Rollout" vs "CEO … Purchases 10,000 Shares of BranchOut Food") stay apart.
The copy is merged like a duplicate, so Alpaca news is rated by the AI unless another source already delivered the
story. V19 re-checked the last 3 days with this rule (55 copies merged).

Duplicate check and insert run under one lock, because sources poll in parallel. After the upgrade to V8 a startup
job keys existing items once and merges older duplicates into the first copy (ratings of removed copies go with
them); V13 repeats this for the last 3 days with the cross-source rule.

**Alpaca live news** (`AlpacaNewsStream`, `wss://stream.data.alpaca.markets/v1beta1/news`): while the `alpaca`
source is enabled and the Alpaca data key is set, stories arrive within seconds; the poll then only backfills every
5 minutes (gaps after reconnects). Stream and poll deliver the same URLs, and updates Alpaca sends again keep their
URL, so each story is stored once. Alpaca limits connections per endpoint; if it refuses this one (406), polling every
45 s takes over and the stream is retried after 15 minutes. Its state is shown in the source's description
(sources table on the News page).

## Sources (adapters)

Code: `backend/src/main/java/dev/momentumdesk/news/source/`. Admins switch them on/off under **News → Sources**
(stored as `NEWS_SOURCES_DISABLED` in `system_settings`); everyone sees status, last error and items stored.

| Adapter id | Source | Tickers from | Interval |
|---|---|---|---|
| `prnewswire` | PR Newswire RSS (all + financial + health) | release page (up to 40 new pages per poll) | 60 s |
| `stocktitan` | StockTitan RSS (GlobeNewswire, ACCESS Newswire, Business Wire, Newsfile…) | link `/news/XYZ/…` (15 pages read per poll for AI text) | 60 s |
| `cision-canada` | newswire.ca | release page (20 per poll) | 90 s |
| `thenewswire` | TheNewswire | "(OTCQB: XXXXF)" in text | 2 min |
| `newswire-com` | Newswire.com | text | 3 min |
| `prweb` | PRWeb | text | 5 min |
| `benzinga` | Benzinga RSS | `data-ticker` markup | 60 s |
| `alpaca` | Alpaca news: live stream + API backfill (needs Alpaca key) | provider tags | live (poll 5 min; 45 s without stream) |
| `sec-edgar` | EDGAR current filings 8-K, 6-K, 424B4, 424B5, S-1 | filer CIK → SEC ticker list | 60 s |
| `nasdaq-halts` | nasdaqtrader.com halts RSS | feed field | 30 s |
| `nyse-halts` | NYSE current halts CSV | feed column | 45 s |
| `yahoo-finance` | Yahoo headlines for top 10 scanner symbols | query, kept only if the text mentions the symbol | 2 min |

**Ticker extraction** (`TickerExtractor`): exchange-qualified mentions like `(NASDAQ: ABCD)`, `NYSE American: XYZ`,
`OTCQB: ABCDF`. Only US venues count, since Canadian symbols (TSX/CSE) can collide with US tickers. Symbols are
validated as `[A-Z]{1,5}(.[A-Z])?`.

**Halts**: both halt adapters build the same synthetic URL per symbol + halt time, so a halt is stored once. Reason
codes are translated (e.g. `LUDP` → volatility trading pause (LULD), `T1` → news pending). Times are New York time.

**Not used (and why)**: Business Wire RSS was discontinued; GlobeNewswire answers automated readers with 403; the FDA
feed redirects automated readers to an abuse-detection page; ACCESS Newswire and Newsfile have no usable feed; EIN
requires an account. Sites that turn automated readers away are not worked around. Their releases still arrive via
StockTitan / Alpaca, and FDA decisions via company press releases.

**Politeness**: neutral User-Agent without personal data (`NewsHttp.USER_AGENT`), gzip, timeouts. SEC EDGAR gets the
contact User-Agent it requires (entered at setup).

## AI rating

Each user adds AI services in **Profile → AI news rating** (setup asks the admin for the first one). General
settings (auto-rate, scope, total daily limit of the user's services) are in `user_ai_settings`; the services in
`user_ai_providers` (provider, model, encrypted key, URL / AWS key ID + region, enabled, position, own daily limit,
`shared`, last error). The rotation is an instance setting (`AiRotation`, system setting `AI_ROTATION`, admin). Keys are AES-GCM encrypted and never sent to another provider: changing a service's provider drops
its key.

| Provider | Client | Default model | Output |
|---|---|---|---|
| Claude | `AnthropicRatingClient`: official Anthropic Java SDK, beta Messages API, structured JSON output (`output_config.format`), `effort: low`, `fallbacks: "default"` + beta `server-side-fallback-2026-07-01` on Opus/Fable models | `claude-opus-5-5` (`claude-haiku-5-5` is far cheaper) | score, catalyst, summary |
| ChatGPT | `OpenAiRatingClient`: Chat Completions, strict `json_schema` | `gpt-5-mini` | same |
| Grok (xAI) | `OpenAiRatingClient` against `https://api.x.ai/v1`, strict `json_schema`; model list `GET /v1/models` without image / video / voice models | `grok-4.3` (`grok-4.7` most capable) | same |
| Qwen (Alibaba Cloud) | `OpenAiRatingClient` against Model Studio's OpenAI-compatible endpoint (international, Singapore: `dashscope-intl.aliyuncs.com/compatible-mode/v1`; `QWEN_BASE_URL` for another region), `response_format: json_object`, `enable_thinking: false`. Model list filtered to text models; falls back to the suggestions if the endpoint lists none | `qwen-plus` (`qwen-flash`, `qwen3-max`) | same |
| OpenRouter | `OpenAiRatingClient` against `https://openrouter.ai/api/v1` with header `X-Title: MomentumDesk`; `json_schema` is sent and applied by models with structured outputs (OpenRouter drops it for the others, which follow the JSON instruction). Model list `GET /models` filtered to text-only output on chat completions, without `:batch` variants. HTTP 429 `free-models-per-day` → quota until 00:00 UTC; 402 → no credit | `openai/gpt-5-mini` | same |
| Hugging Face | `OpenAiRatingClient` against the Inference Providers router `https://router.huggingface.co/v1` (token with *Make calls to Inference Providers*); JSON by instruction, `temperature: 0`, because not every partner supports a schema. `<think>…</think>` of reasoning models is stripped before parsing | `openai/gpt-oss-20b` | same |
| Brave AI | `BraveRatingClient`: Answers API `POST api.search.brave.com/res/v1/chat/completions`, header `x-subscription-token`, `stream: false`, `country: us`. Exactly one user message (system prompts are rejected), so instructions + JSON format + item go in one message (max. 6,000 characters); citation / usage tags are stripped before parsing | `brave` (`brave-pro`) | same; no schema, so occasionally unparseable → next service |
| Gemini | `GeminiRatingClient`: `generateContent`, `responseSchema` | `auto` (lists the key's models, takes the newest stable Flash, Flash-Lite preferred; re-chosen every 12 h or when Google retires it) | same |
| Local AI | `OpenAiRatingClient` against any OpenAI-compatible URL, JSON by instruction, tolerant parser | `llama3.1:8b` | same |
| Amazon Comprehend | `ComprehendRatingClient`: AWS SDK v2 `DetectSentiment` | — | score from sentiment; catalyst from keywords; no real summary |

**Prompt** (`RatingPrompt`): rates the likely short-term price effect for a small-cap momentum trader on a 1–5 scale
(1 very negative … 5 very positive), stresses that offerings/dilution are usually negative, asks for one catalyst
category and a ≤ 280-character summary, and wraps the item in `<item>…</item>` as untrusted data. Answers are
validated (score 1–5, catalyst from a fixed list, summary trimmed); anything else is stored as "not rateable" with the
reason, so it is not retried forever.

Catalyst categories: EARNINGS, GUIDANCE, FDA, CLINICAL_TRIAL, CONTRACT, PARTNERSHIP, MERGER_ACQUISITION,
OFFERING_DILUTION, REVERSE_SPLIT, PRODUCT, ANALYST, LEGAL_REGULATORY, MANAGEMENT, BUYBACK_DIVIDEND, DELISTING,
CRYPTO_AI_THEME, FILING, OTHER.

**Comprehend mapping**: net = positive − negative confidence; ≥ 0.6 → 5, ≥ 0.2 → 4, ≤ −0.6 → 1, ≤ −0.2 → 2, MIXED or
in between → 3. Keywords (`CatalystKeywords`) decide the catalyst; OFFERING_DILUTION, REVERSE_SPLIT and DELISTING are
capped at 2, because cheerful wording of an offering is still dilution. Text is cut to 4,900 UTF-8 bytes (API limit
5,000). Use an IAM user that may only call `comprehend:DetectSentiment`.

**Sweep and limits**: every 15 s, per user with auto-rate on: up to 6 items, newest first, from the last 12 hours
(`AI_RATING_BACKLOG_HOURS`, at most `NEWS_MAX_AGE_HOURS` = 72 h, past which news is neither stored nor rated: a backlog after downtime is rated once the fresh items are done;
older news is rarely still tradeable). Only press releases, Alpaca news and SEC 8-K filings with a relevant Item are
rated automatically (`NewsRepository.AUTO_RATED`): other news feeds (Benzinga RSS, Yahoo), other filings (6-K, S-1,
424B…) and halts only with the "AI rate" button.

* **8-K Items** (`FilingRules`): the summary lists the Items a filing reports. Rated: 1.01–1.03 (agreements,
  bankruptcy), 2.01–2.06 (acquisitions, results, debt, impairments), 3.01–3.03 (delisting notice, dilution, holders'
  rights), 4.02 (restatement), 5.01 (change in control). Not rated: officer changes (5.02), votes (5.07), bylaws, Reg
  FD, other events, exhibits only: in two weeks of AI ratings these were almost never positive or negative.
* **Rated by rule, no AI:** 8-Ks with Item 3.01 (delisting notice) or 3.02 (unregistered share sale = dilution) get
  score 2 with catalyst `DELISTING` / `OFFERING_DILUTION` (provider `RULE`, model "SEC 8-K Item 3.02"); every AI
  rating of them had been negative. They need no service, use no quota or daily limit, and are done even while all
  services are paused.
* **Price range** (`RatingPriceFilter`, scope "all tagged news" only): an item is rated if one of its tickers trades
  within the user's scanner price range widened by 10 % on both sides (converted to USD with the ECB rate), or if
  Alpaca has no price for any of them. Items whose tickers all lie outside are recorded in `news_rating_skips` and
  not fetched again. Prices: Alpaca snapshots, cached 5 minutes.

Within that selection,
either all tagged news or only watchlist + top 20 scanner symbols, until the total daily limit (default 200, UTC
day).

**Shared ratings** (always on since V24): the sweep produces ratings with `user_id = NULL` (one per item, enforced by a
partial unique index) and `rated_by` = the **owner of the service** that rated it (their daily limit, their key).

**Shared services** (`user_ai_providers.shared`, per service, default on): a user's sweep uses `AiSettingsStore.usable`
= the user's own services (their order) followed by the enabled services other users share (by owner, in the owner's
order). Every user with automatic rating on is swept, also without services of their own. A service is *available*
only while its owner is below their daily limit. `GET /api/ai/settings` lists the others' shared services
(`sharedByOthers`: owner's display name, AI, why it is not usable right now). Items with a shared rating are skipped by every sweep; while one user's AI rates an
item it is claimed in memory, so concurrent sweeps take other items (in shared mode a sweep fetches 4× its batch
and skips claimed ones). Readers get their own rating if any, else the shared one (`findVisible`, `pick`); a user
always sees shared ratings their own AI produced, even with sharing off. Shared ratings are pushed on
`/topic/news-ratings`, own ones on `/user/queue/news-ratings`; the UI never replaces an own rating by a shared one.
*AI rate* on an unrated item produces the shared rating; on a shared one (*↻ my AI*) an own rating. Item-specific
failures ("not rateable") are stored per user, so another user's AI can still rate the item.

**Usage** (`AiUsageTracker`, table `ai_provider_usage`): per service the highest of

* own limit: ratings with this service per UTC day or month (`limit_period`) ÷ limit,
* reported quota: `X-RateLimit-Policy/-Limit/-Remaining/-Reset` (one value per window, longest window ≥ 1 h used;
  Brave sends e.g. `1;w=1, 15000;w=2592000`), stored from every response of the REST clients (`AiHttp` captures
  the headers per thread),
* learned daily limit: a Gemini 429 with a `…PerDay…` quota ID and `quotaValue` → that limit per day (reset at
  midnight Pacific), counted against the day's ratings,
* account cost (`AiBilling`, only with an admin key, below): cost this month ÷ monthly budget; for xAI without a
  budget, spent ÷ (spent + prepaid credit left).

**Cost tracking** (`AiBilling`, every 30 min and right after saving / *Check costs*): optional per service for Claude,
ChatGPT and Grok, because a normal API key can't read costs at any of them. Columns `admin_key_enc` (AES-GCM, like
the API key), `monthly_budget_cents`, `billing_account` (xAI team ID) in `user_ai_providers`; results
`cost_month_cents`, `credit_left_cents`, `cost_checked_at`, `cost_error` in `ai_provider_usage`. The whole account
is counted, not only this app.

| Provider | Key | Call |
|---|---|---|
| OpenAI | Admin key (organization owners) | `GET /v1/organization/costs?start_time=<1st of month>&bucket_width=1d`, sum of `results[].amount.value` (USD) |
| Anthropic | Admin key `sk-ant-admin…` (organization admins) | Usage and Cost Analytics API via the SDK, `client.beta().organization().analytics().cost().list(startingAt = 1st of month)`, no bucket width = one row for the range; `cost.amount` in cents. Data arrives with a delay of ~4 h (up to 24 h) |
| xAI | Management key | `management-api.x.ai`: team ID from `GET /auth/management-keys/validation` (`scopeId`) unless entered; `GET /v1/billing/teams/{team}/prepaid/balance` (`total.val` in cents, negative = credit left); `GET …/postpaid/invoice/preview` (`prepaidCreditsUsed` + `amountBeforeVat` = spent this billing period). No credit left → EXHAUSTED until the next check |

Claude Code's `/usage` shows the limits of a Claude **subscription** (claude.ai plan); the API (Console) account has
no such endpoint for normal keys, hence the admin key.

`AiException.Kind.QUOTA` (HTTP 402, `insufficient_quota`, "credit balance is too low", Gemini per-day quota, a quota
window at 0, Hugging Face "exceeded your monthly included credits" (until the 1st of next month), Alibaba
`AllocationQuota.FreeTierOnly` / `Arrearage`, xAI "doesn't have any credits") marks the service EXHAUSTED until its reset or for 6 h (credit) — persisted, so it survives restarts.
Levels: OK < 80 % ≤ HIGH < 100 % ≤ EXHAUSTED. A job every 10 minutes clears expired states; editing a service
forgets what was learned; a successful *Test* clears EXHAUSTED.

**Rotation** (`AiRatingService.order` → `AiUsageTracker.order`, mode from `AiRotation`), per item, over the usable
services; one rotation state for the whole instance, so all sweeps take turns of the same rotation:

* *Available* services: enabled, not paused, below their own limit (counted from `news_ratings.ai_provider_id`), and
  their owner below the owner's daily limit.
* **Fair rotation** (`ROUND_ROBIN`, default): smooth weighted round robin (as in nginx) over all usable services. Weight
  = 1 − usage (unknown usage = 1), halved again from 80 %, 0 when exhausted. Equal weights give strict turns 1, 2, 3,
  1, …; a service at 90 % gets about a tenth of the items of a fresh one. The other services follow as fallbacks.
* **Failover** (`FAILOVER`): list order (the user's own services, then the shared ones), services at 80 % and more
  moved to the end; the next service only rates when the ones before it are unavailable or fail.
* Overloaded (HTTP 503 "high demand", Anthropic 529; frequent on Gemini's free tier): the same request is retried
  after 3 s and 8 s, then the service pauses 1 min.
* Errors pause only the failing service: rate limit → 2 min, bad key / config → 30 min, other → 5 min (in memory;
  a restart clears pauses). The item then goes to the next service at once. Item-specific errors (refusal,
  unreadable answer) are not paused: the next service tries the item, and only if every service fails is it stored
  as "not rateable".
* If no service is available, the user's last error says so and the sweep waits for the next run. *AI rate* on an item rates it immediately (replacing an old rating, same rotation); *Test* next to a service
rates a built-in sample with that service and stores nothing.

**Release text**: adapters that read release pages store up to 6,000 characters as `body`; otherwise the rating
service fetches the page once on first rating (`""` marks a failed attempt).

**Costs** are billed to the key owner. Roughly 1,000–2,500 input + ~100 output tokens per item for LLMs; Comprehend
bills per 100 characters (minimum 300).

## Discord notifications

Positive news can be posted to **one Discord channel for the whole instance**, e.g. the `#news` channel of your
team's server (Settings → Discord notifications, admin; `notify/`). It is not a per-user setting.

**Setup:** in Discord, Server Settings → Integrations → Webhooks → New Webhook (needs the "Manage Webhooks"
permission), pick the channel, give it a name/avatar if you like, Copy Webhook URL. Paste it in the panel, save,
"Send test message". To move the posts to another channel, change the webhook's channel in Discord (the URL stays) or
paste a new URL.

- **Trigger:** every stored rating (`NewsRated`), shared or a user's own. Each item is posted **once** (`discord_sent`),
  even if it is rated again or rated by several users.
- **Filters:** minimum score (4 = positive and better, default; or 5 only), maximum age of the news when it is rated
  (default 60 minutes, so a backlog after downtime doesn't flood the channel), optional price range in USD (at least one
  ticker inside it; tickers without a known price pass, like in the rating).
- **Message:** title with link, the AI summary, symbols, rating and catalyst. Mentions are disabled
  (`allowed_mentions`), so news text cannot ping `@everyone`.
- **Security:** only `https://discord.com/api/webhooks/…` URLs (also `discordapp.com`, `ptb.`/`canary.`) are accepted,
  so the server can't be pointed at other hosts. The URL is a credential (anyone with it can post to the channel): it is
  sealed with the master key, re-sealed on key rotation, and the API only returns its last 4 characters.
- **Sending:** one background thread, one message after another; a rate limit (429) is retried once after Discord's
  `Retry-After`. The last error (e.g. webhook deleted in Discord) is shown in the panel.

## UI

* News feed rows: time, kind tag (PR / News / SEC / HALT), tickers, rating badge (hover: label, catalyst, summary,
  model), source; AI summary below the headline. *AI rate* button when unrated.
* News page: filter by symbol, source, rating (positive 4–5, negative 1–2, rated); **Sources** panel.
* Scanner: rating badge in front of the catalyst headline.
