# API reference

Base: `http://localhost:4217` (through nginx). JSON everywhere. Authenticate with `POST /api/auth/login`, then send
`Authorization: Bearer <token>`. Errors: `{"error": "message"}` with a matching HTTP status. Money values are USD
unless a field says otherwise (`currency`, `*Converted`).

```sh
T=$(curl -s localhost:4217/api/auth/login -H 'Content-Type: application/json' \
      -d '{"login":"admin","password":"…"}' | jq -r .token)
curl -s localhost:4217/api/scanner?preset=MOMENTUM -H "Authorization: Bearer $T" | jq .
```

## Public

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/system/status` | initialised?, market-data state, session, stream status, news-source errors |
| POST | `/api/auth/login` | `{login, password}` (login name or email) → `{token, user}`; 403 before setup. `user.mustChangePassword` = true: only the password change below is allowed until it is done. Also unlocks the user's broker keys and starts their IBKR gateway. `user.credentialsNotice` = true: a password reset deleted the stored broker keys |
| GET | `/api/ibkr/gateway/start?t=…` | (login port only) one-time ticket → signed HttpOnly cookie `md_gw`, redirect to the gateway's login page |
| GET | `/api/ibkr/gateway/auth` | (nginx `auth_request`) valid `md_gw` cookie → 200 + `X-Md-Gateway: <container>`, else 401 |
| GET | `/health` | backend health (internal; used by Docker) |

## Signed in

| Method | Path | Purpose |
|---|---|---|
| GET / PUT | `/api/profile` | user + settings / update display name, time zone |
| PUT | `/api/profile/settings` | scanner criteria, trading defaults, `currency` (`EUR`/`USD`) |
| POST | `/api/profile/password` | `{currentPassword, newPassword}` (min. 12, must differ) → `{token, user}`: a new token for this session; all other sessions of the user end. The broker-key key is re-wrapped with the new password (broker keys stay) |
| POST | `/api/profile/credentials-notice/ack` | the user has read the "broker keys deleted by a password reset" notice |
| POST | `/api/auth/logout` | sign out: locks the broker keys, stops the user's IBKR gateway (the token itself just expires) |
| GET | `/api/ibkr/gateway/status` | `{managed, needed, running, authenticated, loginPort, message}` of the user's own gateway (starts it if needed) |
| POST | `/api/ibkr/gateway/ticket` | `{ticket, loginPort}`: one-time, 60 s; open `https://<host>:<loginPort>/_md/start?t=<ticket>` |
| GET | `/api/fx` | `{currency, usdPerEur, rateDate, source}` latest ECB rate |
| GET | `/api/scanner/presets` | scanner presets |
| GET | `/api/scanner?preset=&limit=` | filtered rows with pillar flags, criteria (USD), update time |
| GET | `/api/market/bars/{symbol}?timeframe=1Min\|5Min\|15Min\|1Hour\|1Day&broker={accountId}` | OHLCV bars from the broker's market (Alpaca data API with the account's keys, or the IBKR gateway) |
| GET | `/api/market/quote/{symbol}?broker={accountId}` | latest snapshot from the broker's market (polled every 2 s by chart and tape) |
| GET | `/api/market/symbol/{symbol}?broker={accountId}` | snapshot + fundamentals |
| POST | `/api/market/focus/{symbol}` | ask the stream to include this symbol (open chart) |
| GET | `/api/news?symbol=&source=&taggedOnly=&limit=` | news with the caller's AI rating |
| GET | `/api/news/sources` | adapter status |
| PUT | `/api/news/sources/{id}` | **admin**: `{enabled}` |
| POST | `/api/news/sources/{id}/refresh` | **admin**: poll now |
| GET / PUT | `/api/ai/settings` | `{autoRate, scope, dailyLimit}`; GET also returns `rotation` (instance), `usedToday`, `connections[]` (with `shared`, `usedToday`, `usage {percent, level OK/HIGH/EXHAUSTED, text, until}`, `pausedUntil`, `lastError`), `sharedByOthers[]` (`{owner, label, status}`: services other users share; `status` null = usable now) and `providers[]` |
| PUT | `/api/ai/rotation` | **admin**: `{rotation: ROUND_ROBIN\|FAILOVER}` for the whole instance → settings |
| POST | `/api/ai/models` | `{provider, apiKey?, connectionId?}` → `[{id, label}]` models the key can use (typed key, or the stored key of that service; not for LOCAL / COMPREHEND; cached 10 min) |
| POST | `/api/ai/connections` | add a service `{provider, model, apiKey, baseUrl, keyId, region, enabled, dailyLimit, limitPeriod, adminKey, monthlyBudget, billingAccount, shared}` (`shared`: null keeps, default on) (`DAY`/`MONTH`; max. 12; LOCAL admin only; `adminKey` + `monthlyBudget` (USD) for cost tracking: ANTHROPIC, OPENAI, GROK; `billingAccount` = xAI team ID) → settings |
| PUT / DELETE | `/api/ai/connections/{id}` | change (`apiKey` / `adminKey`: null keeps, "" removes; `monthlyBudget`: null keeps, 0 removes; a provider change drops the keys) / remove → settings |
| POST | `/api/ai/connections/{id}/costs` | read the account's costs now with the stored admin key → settings (connection `cost {monthUsd, creditLeftUsd, checkedAt, error}`) |
| POST | `/api/ai/connections/{id}/move/{up\|down}` | change the order → settings |
| POST | `/api/ai/connections/{id}/test` | rate a built-in sample with this service; nothing stored |
| POST | `/api/ai/rate/{newsId}` | rate one item now (rotation + failover) |
| GET | `/api/ai/ratings/recent` | ratings of the last 24 h the caller sees (own, else shared; `shared` flag) |
| GET / POST / DELETE | `/api/watchlist`, `/api/watchlist/{id}` | watchlist |
| GET / POST / DELETE | `/api/alerts`, `/api/alerts/{id}` | price alerts (`price` in USD) |
| GET / POST | `/api/brokers` | broker connections / add (keys are write-only, sealed with the user's key) |
| PUT / DELETE | `/api/brokers/{id}` | update / remove |
| GET | `/api/brokers/{id}/account`, `/positions`, `/orders` | live broker data |
| POST | `/api/brokers/{id}/orders` | place order `{symbol, side, qty, type, limitPrice, stopLoss, takeProfit, timeInForce, extendedHours}` (USD) |
| DELETE | `/api/brokers/{id}/orders/{orderId}` | cancel |
| DELETE | `/api/brokers/{id}/positions/{symbol}` | flatten at market |
| GET | `/api/brokers/history` | the caller's order log |
| GET / POST | `/api/journal` | entries (with `*Converted` fields) / create (`currency` = currency of the typed prices) |
| PUT / DELETE | `/api/journal/{id}` | update / delete |
| GET | `/api/journal/stats` | stats in the user's currency |
| POST | `/api/journal/import/{brokerAccountId}` | import Alpaca fills as round trips |
| GET | `/api/reports/tax/years` | years with closed trades |
| GET | `/api/reports/tax/{year}?currency=EUR\|USD&paper=false` | report as JSON; `paper=true` includes trades imported from paper accounts (left out by default) |
| GET | `/api/reports/tax/{year}/pdf`, `/trades.csv`, `/summary.csv` | downloads (same `currency` and `paper` parameters) |

**423 Locked** on any call that needs broker keys: they are locked (signed out, no window open for a while, or the
server restarted). Sign in again; the UI does this automatically.

## Admin

| Method | Path | Purpose |
|---|---|---|
| GET / PUT | `/api/admin/api-keys` | instance API keys (`{NAME: value}`, "" removes) |
| GET / PUT | `/api/admin/recorder` | price recording: `{timeframe: 1Min\|5Min\|15Min, retentionHours: 1-720}`; GET also returns what is stored |
| GET / PUT | `/api/admin/discord` | Discord notifications for the instance: `{webhookUrl, enabled, minScore: 4-5, maxAgeMinutes: 5-1440, minPrice, maxPrice}` (USD, null = no limit); `webhookUrl` null keeps, `""` removes; GET returns only `webhookHint` (last 4 characters), `lastSentAt`, `lastError` |
| POST | `/api/admin/discord/test` | sends a test message to the saved webhook (400 with Discord's reason if it fails) |

## WebSocket `/ws`

See [architecture.md → Realtime](architecture.md#realtime).
