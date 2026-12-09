# Diagrams

UML-style diagrams (Mermaid) of how MomentumDesk is put together and how data moves through it. Text descriptions
of the same parts: [architecture.md](architecture.md), tables: [data-model.md](data-model.md), endpoints:
[api.md](api.md).

1. [Containers (deployment)](#1-containers-deployment)
2. [Backend components](#2-backend-components)
3. [Backend classes: extension points](#3-backend-classes-extension-points)
4. [Frontend components](#4-frontend-components)
5. [Sequence: sign-in and start-up](#5-sequence-sign-in-and-start-up)
6. [Sequence: news → AI rating → price recording](#6-sequence-news--ai-rating--price-recording)
7. [Sequence: chart with history and live candles](#7-sequence-chart-with-history-and-live-candles)
8. [Sequence: placing an order](#8-sequence-placing-an-order)
9. [Sequence: IBKR gateway per user](#9-sequence-ibkr-gateway-per-user)
10. [State: a news item's price recording](#10-state-a-news-items-price-recording)

## 1. Containers (deployment)

Docker Compose services and who talks to whom. Only `ingress` publishes ports (127.0.0.1 by default).

```mermaid
flowchart LR
  subgraph Host["Host (docker compose)"]
    direction LR
    subgraph def["network: default"]
      ING["ingress<br/>nginx + Svelte SPA<br/>:80 → 4217 · :443 → 4218"]
      BE["backend<br/>Micronaut · JVM or native<br/>:8080"]
      DB[("db<br/>postgres:16-alpine<br/>volume pgdata")]
      GM["gateway-manager<br/>Python · Docker socket"]
    end
    subgraph ib["network: ibkr"]
      GW1["momentumdesk-ibkr-1<br/>IBKR Client Portal gateway"]
      GW2["momentumdesk-ibkr-N<br/>one per signed-in IBKR user"]
    end
    SOCK[["/var/run/docker.sock"]]
  end

  U(("Browser")) -- "HTTP :4217<br/>/ static · /api · /ws" --> ING
  U -- "HTTPS :4218<br/>IBKR login, cookie-checked" --> ING
  ING -- "/api, /ws (proxy)" --> BE
  ING -- "auth_request: which gateway?" --> BE
  ING -- "IBKR login pages" --> GW1
  BE -- JDBC --> DB
  BE -- "start / stop / list user N<br/>bearer token" --> GM
  GM --> SOCK
  SOCK -. "creates / removes" .-> GW1 & GW2
  BE -- "REST: account, orders, history" --> GW1 & GW2

  BE -- "REST + WebSocket" --> ALP["Alpaca<br/>market data · news · trading"]
  BE -- "RSS / Atom / HTML / CSV" --> NEWS["News sources<br/>StockTitan, PR Newswire, Benzinga, SEC EDGAR, halts …"]
  BE -- HTTPS --> AI["AI providers<br/>Claude · OpenAI · Gemini · Brave · Comprehend · local"]
  BE -- HTTPS --> MISC["ECB rates · FMP · Finnhub · SEC directory"]
```

| Container                | Image                                   | Holds state                                       | Talks to                                 |
| ------------------------ | --------------------------------------- | ------------------------------------------------- | ---------------------------------------- |
| `ingress`                | built from `frontend/` (nginx)          | no                                                | backend, IBKR gateways (login port only) |
| `backend`                | `momentumdesk-backend:native` or `:jvm` | in memory only (unlocked user keys, stream state) | db, gateway-manager, gateways, internet  |
| `db`                     | `postgres:16-alpine`                    | everything persistent                             | —                                        |
| `gateway-manager`        | `docker/gateway-manager`                | no                                                | Docker socket                            |
| `momentumdesk-ibkr-<id>` | `momentumdesk-ibkr-gateway`             | IBKR session                                      | IBKR                                     |

## 2. Backend components

Packages under `backend/src/main/java/dev/momentumdesk` and the main calls between them. Solid arrows are method
calls, dotted arrows are application events (`ApplicationEventPublisher` → `@EventListener`) or WebSocket pushes.

```mermaid
flowchart TB
  subgraph web["HTTP / WebSocket entry"]
    CTRL["Controllers<br/>Auth · Profile · Scanner · Market · News · Ai<br/>Broker · Journal · Report · Alert · Watchlist · Admin · Recorder"]
    HUB["realtime.Hub / HubSocket<br/>/ws topics and user queues"]
  end

  subgraph auth["auth"]
    AC[AuthController] --> TI[TokenIssuer]
    AC --> UK[UserKeys]
    AC --> SP[SessionPresence]
  end

  subgraph news["news + news.source"]
    NS[NewsService] --> AD["NewsAdapter × 12<br/>RssAdapter family, SecEdgar, Yahoo, Alpaca, halts"]
    ANS[AlpacaNewsStream] --> NS
    NS --> DUP[Duplicates]
    NS --> TX[TickerExtractor]
    NS --> NR[(NewsRepository)]
  end

  subgraph ai["ai"]
    ARS[AiRatingService] --> RC["RatingClient<br/>Anthropic · OpenAI · Gemini · Brave · Comprehend"]
    ARS --> RP[RatingPrompt]
    ARS --> RR[(NewsRatingRepository)]
    ARS --> UT[AiUsageTracker]
  end

  subgraph market["market + market.recorder"]
    MC[MarketController] --> BMD[BrokerMarketData]
    BMD --> ADC[AlpacaDataClient]
    MSS[MarketStreamService]
    SD[SecDirectory]
    FS[FundamentalsService]
    PR[PriceRecorder] --> ADC
    PR --> PBS[(PriceBarStore)]
    MC --> PBS
    RS[RecorderSettings] --> PBS
  end

  subgraph scan["scanner"]
    SS[ScannerService] --> ADC
    SS --> FS
  end

  subgraph broker["broker"]
    OS[OrderService] --> OV[OrderValidator]
    OS --> BR[BrokerRegistry]
    BR --> BC["BrokerConnector<br/>Alpaca · IBKR"]
    BR --> BS[BrokerSecrets]
    BR --> IG[IbkrGateways]
  end

  subgraph other["journal · reports · alerts · system"]
    TIS[TradeImportService] --> OS
    TRS[TaxReportService] --> ECB[EcbRates]
    AS[AlertService]
    AKS[ApiKeyService]
  end

  CTRL --> AC & NS & ARS & MC & SS & OS & TIS & TRS & AS & RS
  BMD --> OS
  SP --> IG
  SP --> UK
  BS --> UK
  NS --> SD
  NS -.->|"/topic/news"| HUB
  ARS -.->|"NewsRated"| PR
  ARS -.->|"/user/queue/news-ratings<br/>/topic/news-ratings"| HUB
  PR -.->|"/topic/recordings"| HUB
  SS -.->|"/topic/scanner"| HUB
  MSS -.->|"/topic/trades/SYM<br/>/topic/bars/SYM"| HUB
  MSS -->|"trade listener"| AS
  AS -.->|"/user/queue/alerts"| HUB
  HUB -.->|"UserPresence"| SP
  AKS -.->|"ApiKeysChanged"| MSS & ANS
```

`NewsStored` is published for every stored item but has no listener at the moment: rating is pulled by
`AiRatingService.sweep` (every 15 s) instead of pushed.

**Scheduled jobs** (all in the backend, independent of signed-in users):

| Class.method                                      | Every       | Calls                                          |
| ------------------------------------------------- | ----------- | ---------------------------------------------- |
| `NewsService.tick`                                | 5 s         | due `NewsAdapter.fetch` → `ingest`             |
| `NewsService.keyStoredItems`                      | 1 h         | merges stored duplicates                       |
| `AlpacaNewsStream.supervise`                      | 15 s        | keeps the Alpaca news WebSocket open           |
| `AiRatingService.sweep`                           | 15 s        | unrated items → `RatingClient.complete`        |
| `ScannerService.scan`                             | 15 s        | Alpaca movers / snapshots → score              |
| `PriceRecorder.record`                            | 60 s        | `PriceBarStore.pending` → Alpaca bars → `save` |
| `PriceRecorder.purge`                             | 1 h         | `expire_recorded_prices()`                     |
| `SessionPresence.sweep`                           | 30 s        | idle users: lock keys, stop gateway            |
| `IbkrSessionKeeper.tickle`                        | 55 s        | keeps IBKR sessions alive                      |
| `SecDirectory.refresh`                            | 24 h        | SEC ticker list                                |
| `AiUsageTracker.refresh` / `AiBilling.refreshAll` | 10 / 30 min | provider usage and billing                     |

## 3. Backend classes: extension points

The interfaces new sources, AI providers and brokers plug into.

```mermaid
classDiagram
  direction LR

  class NewsAdapter {
    <<interface>>
    +id() String
    +name() String
    +description() String
    +interval() Duration
    +fetch(AdapterContext) List~Draft~
  }
  class RssAdapter {
    <<abstract>>
  }
  NewsAdapter <|.. RssAdapter
  RssAdapter <|-- PrNewswireAdapter
  RssAdapter <|-- PrWebAdapter
  RssAdapter <|-- BenzingaAdapter
  RssAdapter <|-- StockTitanAdapter
  RssAdapter <|-- CisionCanadaAdapter
  RssAdapter <|-- NewswireComAdapter
  RssAdapter <|-- TheNewswireAdapter
  NewsAdapter <|.. YahooFinanceAdapter
  NewsAdapter <|.. SecEdgarAdapter
  NewsAdapter <|.. AlpacaNewsAdapter
  NewsAdapter <|.. NasdaqHaltsAdapter
  NewsAdapter <|.. NyseHaltsAdapter

  class NewsService {
    +tick()
    +ingest(NewsAdapter, List~Draft~)
    +keyStoredItems()
    +purge()
  }
  NewsService o-- "12" NewsAdapter
  NewsService ..> Duplicates : sameRelease / rewrite

  class RatingClient {
    <<interface>>
    +supports(AiProvider) boolean
    +complete(Config, system, user) String
  }
  RatingClient <|.. AnthropicRatingClient
  RatingClient <|.. OpenAiRatingClient
  RatingClient <|.. GeminiRatingClient
  RatingClient <|.. BraveRatingClient
  RatingClient <|.. ComprehendRatingClient
  class AiRatingService {
    +sweep()
    +rateNow(userId, newsId) RatingView
  }
  AiRatingService o-- RatingClient
  AiRatingService ..> NewsRated : publishes

  class BrokerConnector {
    <<interface>>
    +account() AccountInfo
    +positions() List~Position~
    +openOrders() List~BrokerOrder~
    +place(OrderRequest) OrderResult
    +cancel(orderId)
    +closePosition(symbol) OrderResult
  }
  BrokerConnector <|.. AlpacaBrokerConnector
  BrokerConnector <|.. IbkrBrokerConnector
  class BrokerRegistry {
    +connectorFor(BrokerAccount) BrokerConnector
  }
  class OrderService {
    +connector(userId, accountId) BrokerConnector
    +place(userId, accountId, OrderRequest) OrderResult
  }
  OrderService --> BrokerRegistry
  BrokerRegistry ..> BrokerConnector : creates

  class MarketData {
    <<interface>>
    +bars(symbol, timeframe) List~Bar~
    +snapshot(symbol) Optional~Snapshot~
  }
  class BrokerMarketData {
    +forAccount(userId, accountId) MarketData
  }
  BrokerMarketData ..> MarketData : Alpaca data API or IBKR gateway

  class PriceRecorder {
    +rated(NewsRated)
    +record()
    +purge()
    triggers(NewsItem, score)$ boolean
  }
  class PriceBarStore {
    +track(symbol, newsId, since, until)
    +pending() List~Recording~
    +save(symbol, timeframe, bars, keep) int
    +bars(symbol, timeframe, before, keep) List~Bar~
    +states(newsIds) Map
    +purge() int
  }
  PriceRecorder --> PriceBarStore
  PriceRecorder --> RecorderSettings
  NewsRated ..> PriceRecorder : event
```

## 4. Frontend components

SvelteKit SPA in `frontend/src`. Pages use components; components share state through rune stores in `lib/`; all
server access goes through `api.ts` (REST with JWT) and `stream.svelte.ts` (one WebSocket).

```mermaid
flowchart LR
  subgraph routes["routes/"]
    L["+layout.svelte<br/>auth gate · BootProgress · top bar"]
    D["+page.svelte<br/>dashboard"]
    TR["trading/"]
    NW["news/"]
    J["journal/"]
    P["profile/"]
    LG["login/ · change-password/"]
  end

  subgraph comps["lib/components/"]
    ST[ScannerTable]
    PC[PriceChart]
    OT[OrderTicket]
    TP[Tape]
    NF[NewsFeed]
    WL[Watchlist]
    AP[AlertsPanel]
    BT[BrokerToggle]
    EC[EquityChart]
    JC[JournalCalendar]
    TE[TaxExport]
    AIS[AiSettingsPanel]
    RSP[RecorderSettingsPanel]
    RB[RatingBadge]
    MCk[MarketClock]
    BP[BootProgress]
  end

  subgraph stores["lib/ (state + I/O)"]
    AU["auth.svelte.ts<br/>token, user"]
    SE["session.svelte.ts<br/>profile, brokers, brokerId"]
    STR["stream.svelte.ts<br/>WebSocket, subscribe"]
    QU["quotes.svelte.ts<br/>2 s quote polling"]
    RA["ratings.svelte.ts<br/>ratings by news id"]
    FX["fx.svelte.ts<br/>currency, ECB rate"]
    API["api.ts<br/>fetch + JWT"]
    CC["chart/CandleChart.ts<br/>canvas"]
    IND["indicators.ts"]
  end

  L --> BP
  L --> SE & STR & RA & FX
  D --> ST & PC & OT & TP & NF & WL & AP & BT
  NW --> NF
  J --> EC & JC & TE
  P --> AIS & RSP
  LG --> AU

  PC --> CC & IND & MCk & QU & STR
  TP --> QU & STR
  NF --> RB & RA & STR
  ST --> RB

  SE --> API
  RA --> API & STR
  FX --> API
  QU --> API
  API --> AU
  API == "REST /api/…" ==> BE(("backend"))
  STR == "WebSocket /ws" ==> BE
```

| Store / component | REST                                                                           | WebSocket topics                                  |
| ----------------- | ------------------------------------------------------------------------------ | ------------------------------------------------- |
| `session`         | `GET /api/profile`, `GET /api/brokers`                                         | —                                                 |
| `fx`              | `GET /api/fx`                                                                  | —                                                 |
| `ratings`         | `GET /api/ai/ratings/recent`, `GET /api/ai/settings`, `POST /api/ai/rate/{id}` | `/user/queue/news-ratings`, `/topic/news-ratings` |
| `ScannerTable`    | `GET /api/scanner`, `GET /api/scanner/presets`                                 | `/topic/scanner`                                  |
| `PriceChart`      | `GET /api/market/bars/{sym}`, `POST /api/market/focus/{sym}`                   | `/topic/trades/{sym}`, `/topic/bars/{sym}`        |
| `Tape`            | (quotes) `GET /api/market/quote/{sym}`                                         | `/topic/trades/{sym}`                             |
| `NewsFeed`        | `GET /api/news`                                                                | `/topic/news`, `/topic/recordings`                |
| `OrderTicket`     | `POST /api/brokers/{id}/orders`, `DELETE /api/brokers/{id}/positions/{sym}`    | —                                                 |
| `AlertsPanel`     | `/api/alerts`                                                                  | `/user/queue/alerts`                              |

## 5. Sequence: sign-in and start-up

```mermaid
sequenceDiagram
  autonumber
  actor U as User
  participant B as Browser (login, +layout)
  participant N as nginx
  participant AC as AuthController
  participant UK as UserKeys
  participant SP as SessionPresence
  participant IG as IbkrGateways
  participant H as Hub
  participant DB as PostgreSQL

  U->>B: login name + password
  B->>N: POST /api/auth/login
  N->>AC: (rate-limited 10/min per IP)
  AC->>DB: find user
  AC->>AC: PasswordHasher.matches (PBKDF2)
  AC->>UK: unlock(user, password)
  Note right of UK: user key unwrapped,<br/>kept in memory only
  AC->>SP: signedIn(userId)
  SP->>IG: ensure(userId) if IBKR account
  AC-->>B: JWT (roles, token version)
  B->>N: WebSocket /ws, then auth frame
  N->>H: upgrade
  H-->>B: authenticated
  H--)SP: UserPresence(connected)
  par BootProgress steps
    B->>AC: GET /api/profile
  and
    B->>AC: GET /api/brokers
  and
    B->>AC: GET /api/fx
  end
  B->>H: subscribe /topic/news, /topic/scanner, /user/queue/…
  Note over B: dashboard rendered
```

## 6. Sequence: news → AI rating → price recording

Runs whether or not anyone is signed in.

```mermaid
sequenceDiagram
  autonumber
  participant SRC as News source / Alpaca stream
  participant NS as NewsService
  participant DUP as Duplicates
  participant DB as PostgreSQL
  participant H as Hub
  participant AR as AiRatingService
  participant AI as AI provider
  participant PR as PriceRecorder
  participant PBS as PriceBarStore
  participant ALP as Alpaca data API
  participant B as Browsers

  loop every 5 s (per adapter interval)
    NS->>SRC: NewsAdapter.fetch()
    SRC-->>NS: drafts → ingest(adapter, drafts)
  end
  SRC--)NS: AlpacaNewsStream pushes live items
  NS->>NS: TickerExtractor + SecDirectory: symbols
  NS->>DUP: same URL / headline / reworded copy?
  alt duplicate
    NS->>DB: add tickers / text to the first copy
  else new
    NS->>DB: INSERT news_items
    NS--)H: /topic/news
    H--)B: new item in NewsFeed
  end

  loop every 15 s
    AR->>DB: unrated tagged items, newest first (7 days)
    AR->>AI: RatingClient.complete(prompt with item)
    AI-->>AR: score 1–5, summary
    AR->>DB: INSERT news_ratings
    AR--)H: /user/queue/news-ratings
    H--)B: RatingBadge
    AR--)PR: NewsRated(item, score)
  end

  opt score ≥ 3 and press release or Alpaca news with symbols
    PR->>PBS: track(symbol, newsId, published − 2 h, published + 96 h)
    PR--)H: /topic/recordings {RECORDING}
    H--)B: ⏺ REC mark
  end

  loop every 60 s
    PR->>PBS: pending()
    PR->>ALP: SIP bars up to now − 16 min (100 symbols per request)
    PR->>ALP: IEX bars for the latest minutes
    PR->>PBS: save(bars) → price_bars
    Note right of DB: trigger deletes bars<br/>older than 100 h
  end
```

## 7. Sequence: chart with history and live candles

```mermaid
sequenceDiagram
  autonumber
  participant PC as PriceChart
  participant CC as CandleChart (canvas)
  participant MC as MarketController
  participant BMD as BrokerMarketData
  participant MD as MarketData (Alpaca / IBKR)
  participant PBS as PriceBarStore
  participant MSS as MarketStreamService
  participant H as Hub

  PC->>MC: GET /api/market/bars/SYM?timeframe=5Min&broker=id
  MC->>BMD: forAccount(user, broker)
  BMD-->>MC: MarketData
  MC->>MD: bars(SYM, 5Min)
  MD-->>MC: broker bars
  MC->>PBS: bars(SYM, stored timeframe, before first broker bar)
  PBS-->>MC: recorded bars
  MC->>MC: combine() to chart timeframe, withRecorded()
  MC-->>PC: ChartBar[] (recorded = true for history)
  PC->>CC: setData (recorded bars in muted colours)
  PC->>MC: POST /api/market/focus/SYM
  MC->>MSS: focus(SYM) → Alpaca WebSocket subscription
  PC->>H: subscribe /topic/trades/SYM, /topic/bars/SYM
  loop live
    MSS--)H: trade / 1-min bar
    H--)PC: update the last candle
    PC->>CC: upsert, new candle at each timeframe boundary
  end
```

## 8. Sequence: placing an order

```mermaid
sequenceDiagram
  autonumber
  actor U as User
  participant OT as OrderTicket
  participant BCt as BrokerController
  participant OS as OrderService
  participant OV as OrderValidator
  participant BR as BrokerRegistry
  participant BS as BrokerSecrets
  participant C as BrokerConnector
  participant X as Alpaca / IBKR gateway
  participant DB as PostgreSQL

  U->>OT: side, qty, type, price
  opt live account
    OT->>U: confirm live order
  end
  OT->>BCt: POST /api/brokers/{id}/orders
  BCt->>OS: place(user, account, request)
  OS->>OS: live account? needs "Allow live orders"
  OS->>OV: validate (symbol, qty, prices, order type)
  OS->>BR: connectorFor(account)
  BR->>BS: broker keys (needs unlocked user key, else 423)
  BR-->>OS: AlpacaBrokerConnector / IbkrBrokerConnector
  OS->>C: place(request)
  C->>X: REST order
  X-->>C: order id, status
  OS->>DB: INSERT order_records
  OS-->>OT: brokerOrderId, status, message
```

## 9. Sequence: IBKR gateway per user

```mermaid
sequenceDiagram
  autonumber
  actor U as User
  participant B as Browser
  participant N as nginx :4218
  participant BE as Backend (IbkrGateways, IbkrGatewayController)
  participant GM as gateway-manager
  participant D as Docker
  participant GW as momentumdesk-ibkr-ID

  BE->>GM: POST start user ID (bearer token)
  GM->>D: run fixed image, fixed limits, network ibkr
  D-->>GW: container started
  U->>B: "Log in to IBKR"
  B->>BE: POST /api/ibkr/gateway/ticket (one-time, 60 s)
  B->>N: HTTPS :4218 with ticket
  N->>BE: auth_request
  BE-->>N: user ID → signed HttpOnly cookie
  N->>GW: proxy IBKR login page
  U->>GW: IBKR credentials + 2FA
  loop every 55 s
    BE->>GW: tickle (IbkrSessionKeeper)
  end
  Note over BE,GM: sign-out or no window for SESSION_IDLE_GRACE
  BE->>GM: stop user ID
  GM->>D: remove container
```

## 10. State: a news item's price recording

```mermaid
stateDiagram-v2
  [*] --> Unrated: stored
  Unrated --> NotRecorded: rated 1–2, or kind/source not counted
  Unrated --> Recording: rated ≥ 3 (press release or Alpaca news, has symbols)
  Recording --> Recording: every 60 s bars fetched and saved
  Recording --> Recorded: 96 h after publication
  Recorded --> [*]: recording row deleted after expiry (100 h)
  NotRecorded --> [*]: news deleted after 72 hours
  note right of Recording
    feed mark: ⏺ REC (same for every user)
    viewing or signing in does not stop it
  end note
  note right of Recorded
    feed mark: recorded
    bars visible until each is 100 h old
  end note
```
