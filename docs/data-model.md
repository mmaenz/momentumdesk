# Data model

PostgreSQL 16, schema managed by Flyway (`backend/src/main/resources/db/migration`). Entities are Java records with
Micronaut Data JDBC (`@MappedEntity`). All prices and money columns are **USD**.

| Table | Purpose | Notes |
|---|---|---|
| `users` | accounts | `username` and `email` unique; `role` ADMIN/USER; `timezone` for journal/tax dates; `must_change_password`; `token_version` (in every token, raised on password change/reset → old sessions end); `cred_salt` + `cred_key` (the user's broker-key key, wrapped with PBKDF2(password) and the master key; cleared by an admin reset); `credentials_notice` (a reset deleted the broker keys, shown until confirmed) |
| `user_settings` | per-user preferences | criteria, trading defaults, `currency` (default EUR), default broker |
| `system_settings` | instance key/value | API keys (`secret`=true → encrypted), `NEWS_SOURCES_DISABLED`, `AI_ROTATION` (`ROUND_ROBIN` / `FAILOVER`) |
| `broker_accounts` | Alpaca/IBKR connections | `api_key_enc`, `api_secret_enc` sealed with the owner's key (`v2.user.…`, bound to `broker:<user>:<account>:key/secret`); `paper` flag |
| `order_records` | every order sent | broker order id, status, message |
| `watchlist_items` | watchlist | unique (user, symbol) |
| `price_alerts` | alerts | `direction` ABOVE/BELOW, `price` USD, `triggered_at` |
| `journal_entries` | trades | `fees`, `source` (ALPACA for imports), `external_ref` unique per user+source |
| `symbol_fundamentals` | float cache | shares outstanding / float + source, refreshed after 7 days |
| `news_items` | news, filings, halts | `url` unique; `symbols` like `,ABC,XYZ,`; `source_id` = adapter id; `kind`; `body` = release text (not sent to browsers); `title_key` = normalised headline for the duplicate check (`""` = checked, not comparable) |
| `user_ai_settings` | AI rating settings per user | `auto_rate`, `scope`, `daily_limit` (all services), `rotation` (unused since V24: instance setting `AI_ROTATION`), `last_error` |
| `user_ai_providers` | the user's AI services | `provider`, `model`, `api_key_enc` encrypted, `base_url` (local), `key_id` + `region` (Comprehend), `enabled`, `position` (order), `daily_limit` (own, null = none), `last_error` |
| `news_ratings` | AI ratings | `user_id` NULL = the item's shared rating (one per item), else the user's own (unique per news + user); `rated_by` = whose AI made it (daily limits); `score` 1–5 or null with `error`; `ai_provider_id` = service that rated it |
| `ai_provider_usage` | quota state per AI service | quota from provider headers (`quota_limit`, `quota_remaining`, `quota_window_s`, `quota_reset_at`), `learned_daily_limit` (Gemini), `exhausted_until` + reason |

## Migrations

| Version | Content |
|---|---|
| V1 | initial schema |
| V2 | `users.username`, `system_settings` |
| V3 | journal fees, source, external ref (import idempotency) |
| V4 | news `source_id`, `kind`, `body`; `user_ai_settings`; `news_ratings` |
| V5 | `user_ai_settings.key_id`, `region` (Amazon Comprehend) |
| V6 | `user_settings.currency` (default EUR) |
| V7 | several AI services per user (`user_ai_providers`, the old single setting copied as first entry), `rotation`, `news_ratings.ai_provider_id`; `users.must_change_password`, `token_version` |
| V8 | `news_items.title_key` (one stored copy per press release) |
| V9 | shared ratings: `news_ratings.user_id` nullable, `rated_by`; earliest successful rating per item becomes the shared one |
| V10 | `user_ai_providers.limit_period` (DAY / MONTH), `ai_provider_usage` |
| V11 | cost tracking: `user_ai_providers.admin_key_enc`, `admin_key_hint`, `monthly_budget_cents`, `billing_account`; `ai_provider_usage.cost_month_cents`, `credit_left_cents`, `cost_checked_at`, `cost_error` |
| V12 | per-user credential keys (broker keys sealed with a key wrapped by the user's password) |
| V13 | re-check recent press releases for duplicates (`title_key` cleared for 3 days) |
| V14 | clear "0 of 0" quota rows |
| V15 | `recorded_symbols`, `price_bars_1m` (was a TimescaleDB hypertable until V17) |
| V16 | `price_bars` with a `timeframe` column replaces `price_bars_1m` (bars kept as `1Min`), expiry 96 h; recordings fetched again in the new default timeframe |
| V17 | back to plain PostgreSQL: `price_bars` becomes a normal table with an index on `t`; expiry in `price_recorder_retention`, functions `expire_price_bars()` / `expire_recorded_prices()`, statement trigger `price_bars_expire` (deletes expired bars on every save) |
| V18 | `DROP EXTENSION timescaledb`, outside a transaction (`V18__drop_timescaledb.sql.conf`: inside one, it blocks Flyway's second connection forever while TimescaleDB is loaded) |
| V19 | `title_key` cleared for press releases and news of the last 3 days: re-checked with the reworded-copy rule (`Duplicates.rewrite`) |
| V20 | `recording_news` (news item ↔ recorded symbol: the feed's ⏺ REC / recorded marks); running recordings extended to 96 h |
| V21 | `recording_news.until`: each news item has its own recording window (96 h after it) |
| V22 | `news_rating_skips` (news item, user, ticker, price): left out by the automatic rating because the price was outside the user's scanner range ±10 % |
| V23 | `discord_channel` (one row: the instance's sealed Discord webhook URL, filters, last result) and `discord_sent` (news items already posted) |
| V24 | `user_ai_providers.shared` (other users' runs may use the service; existing ones shared); `AI_SHARED_RATINGS` removed: ratings are always shared |

**Never edit an applied migration**; add `V7__…sql`. Flyway refuses to start if an applied file changed (checksum).

Handy queries:

```sh
docker compose exec db psql -U momentum momentum
```
```sql
select source_id, kind, count(*) from news_items group by 1, 2 order by 3 desc;
select score, count(*) from news_ratings group by 1 order by 1;
select id, username, role, created_at from users;
-- recorded prices: symbols, bars, chunks
select symbol, since, until, synced_until from recorded_symbols order by since desc;
select symbol, timeframe, count(*), min(t), max(t) from price_bars group by 1, 2 order by 3 desc;
select hours from price_recorder_retention;   -- expiry in effect
select expire_recorded_prices();               -- delete expired bars/recordings now
```
