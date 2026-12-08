# Trading, journal and tax report

## Scanner

`ScannerService` (every `SCANNER_INTERVAL`):

1. universe = Alpaca top movers (50) + most actives (100), common-stock tickers only;
2. snapshots: last price, previous close, open/high/low, volume;
3. relative volume = today's volume ÷ 30-session average daily volume (cached per day);
4. float: FMP free float → SEC XBRL shares outstanding → Finnhub (source in the Float tooltip);
5. catalyst = newest non-halt news/filing in the last 24 h;
6. 5-minute change from 1-minute bars + live stream;
7. score = capped mix of % change (≤ 200), relative volume (≤ 50, ×2), small float, news and 5-min momentum.

Each user's criteria filter this shared list on request. Presets: **Five pillars** (price range, up big, rel. volume,
low float, news; a row meeting all five is highlighted), Top gainers, Gap scanner, High of day (within 2%), Running up
(+2% in 5 min), Low float, News movers. A sound plays when a new symbol appears.

The price range is entered in your currency and converted to USD for filtering.

## Orders

Order ticket (dashboard): long/short, LIMIT or MARKET, DAY/GTC, pre/after-hours, optional **stop loss** and **take
profit**. Both set → bracket order; one set → OTO. Quantity can be sized from *risk per trade*:
`qty = risk ÷ |entry − stop|`. Hotkeys (opt-in): Shift+B buy, Shift+S short, Shift+F flatten.

Validation (`OrderValidator`): symbol format, qty > 0, limit price for LIMIT, stop/target positive and on the correct
side of the entry (long: stop < entry < target; short: reversed).

**Currency**: inputs are in your display currency, converted to USD and rounded to the US tick ($0.01 from $1,
$0.0001 below). The ticket shows the exact USD prices that will be sent.

Live orders require: a non-paper broker connection, *Allow live orders* in the profile, and a confirmation dialog for
each order. Every order is logged in `order_records`.

### Brokers

| | Alpaca | Interactive Brokers |
|---|---|---|
| API | Trading API v2 (paper or live keys) | Client Portal Web API via the user's own gateway container |
| Brackets | native `order_class: bracket` / `oto` | parent + child orders; confirmation prompts are answered automatically (max 5) |
| Session | API keys, sealed with the user's password-protected key: usable while signed in | **Log in to IBKR** on the dashboard (own gateway, started at sign-in, stopped at sign-out / idle); kept alive every 55 s; IBKR ends it daily |
| Market data | data API with the account's keys | gateway history + snapshots (polled every 2 s) |
| Fills import | full history (`/v2/account/activities/FILL`, paged) | not available (API returns 7 days) |

## Journal

Trades with setup tag, notes and fees; stats (win rate, profit factor, avg win/loss, best/worst) and equity curve.

**Import from Alpaca** (`TradeImportService`): reads all fills, matches them FIFO into round trips (long and short),
stores them with `source = ALPACA` and a reference `entryFillId>exitFillId` (unique, so repeating the import adds
only new trades and keeps your notes/setup/fees).

P&L (USD, as traded) = gross (qty × (exit − entry), sign by side) − fees. Displayed in your currency: each leg at the
ECB rate of its date. Typing prices in EUR converts each leg at its date's rate; unchanged fields keep their exact
original USD value when editing.

## Tax report

Journal → *Tax report & export*. Preselects your currency. **Paper trading is left out** by default: trades imported
from a paper (simulated) broker account are not taxable. *Include paper trading* adds them, marked `(paper)` in the
source column, with a warning in the PDF; the summary CSV states either way how many paper trades there were
(`paper_trades_included` / `paper_trades_not_included`). Trades entered by hand always count.

| Rule | Detail |
|---|---|
| Year | a trade belongs to the year it was **closed**, in your profile time zone |
| Long | cost = qty × entry, proceeds = qty × exit |
| Short | proceeds from the opening sale, cost from the buy-back |
| Result | proceeds − cost − fees |
| EUR | each leg at the ECB euro reference rate of its own date (cost at purchase date, proceeds at sale date); weekends/holidays use the last published rate |
| Not included | open positions, wash sales, loss carry-forwards. Not tax advice: compare with the broker's statement (1099-B, Jahressteuerbescheinigung) |

Exports: PDF (A4 landscape: summary with KPIs, monthly chart/table, every trade, per-symbol results; written by a
small built-in PDF writer, no AWT), trades CSV and summary CSV (`;`-separated, quoted where needed, decimal comma for EUR / point for USD, ISO dates, UTF-8, formula
injection escaped). Column list: see the root README.
