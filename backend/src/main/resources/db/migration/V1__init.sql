CREATE TABLE users (
    id              BIGSERIAL PRIMARY KEY,
    email           VARCHAR(255) NOT NULL UNIQUE,
    password_hash   VARCHAR(255) NOT NULL,
    display_name    VARCHAR(100) NOT NULL,
    role            VARCHAR(20)  NOT NULL DEFAULT 'USER',
    timezone        VARCHAR(64)  NOT NULL DEFAULT 'America/New_York',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE user_settings (
    user_id                  BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    min_price                NUMERIC(12,4) NOT NULL DEFAULT 2,
    max_price                NUMERIC(12,4) NOT NULL DEFAULT 20,
    max_float_millions       NUMERIC(12,2) NOT NULL DEFAULT 20,
    min_rel_volume           NUMERIC(10,2) NOT NULL DEFAULT 5,
    min_change_pct           NUMERIC(10,2) NOT NULL DEFAULT 10,
    min_volume               BIGINT        NOT NULL DEFAULT 100000,
    require_news             BOOLEAN       NOT NULL DEFAULT FALSE,
    sound_alerts             BOOLEAN       NOT NULL DEFAULT TRUE,
    hotkeys_enabled          BOOLEAN       NOT NULL DEFAULT FALSE,
    live_trading_enabled     BOOLEAN       NOT NULL DEFAULT FALSE,
    risk_per_trade           NUMERIC(12,2) NOT NULL DEFAULT 100,
    reward_risk_ratio        NUMERIC(6,2)  NOT NULL DEFAULT 2,
    default_stop_cents       NUMERIC(8,4)  NOT NULL DEFAULT 0.20,
    default_broker_account_id BIGINT
);

CREATE TABLE broker_accounts (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type            VARCHAR(20)  NOT NULL,
    label           VARCHAR(100) NOT NULL,
    paper           BOOLEAN      NOT NULL DEFAULT TRUE,
    api_key_enc     TEXT,
    api_secret_enc  TEXT,
    api_key_hint    VARCHAR(16),
    ibkr_account_id VARCHAR(64),
    gateway_url     VARCHAR(255),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_broker_accounts_user ON broker_accounts(user_id);

CREATE TABLE order_records (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    broker_account_id BIGINT       NOT NULL,
    broker_order_id   VARCHAR(128),
    symbol            VARCHAR(16)  NOT NULL,
    side              VARCHAR(8)   NOT NULL,
    qty               BIGINT       NOT NULL,
    order_type        VARCHAR(16)  NOT NULL,
    limit_price       NUMERIC(14,4),
    stop_loss         NUMERIC(14,4),
    take_profit       NUMERIC(14,4),
    status            VARCHAR(32)  NOT NULL,
    message           TEXT,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_order_records_user ON order_records(user_id, created_at DESC);

CREATE TABLE watchlist_items (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    symbol      VARCHAR(16) NOT NULL,
    note        VARCHAR(255),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, symbol)
);

CREATE TABLE journal_entries (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    symbol       VARCHAR(16)   NOT NULL,
    side         VARCHAR(8)    NOT NULL,
    qty          BIGINT        NOT NULL,
    entry_price  NUMERIC(14,4) NOT NULL,
    exit_price   NUMERIC(14,4),
    entry_time   TIMESTAMPTZ   NOT NULL,
    exit_time    TIMESTAMPTZ,
    setup        VARCHAR(64),
    notes        TEXT,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_journal_user ON journal_entries(user_id, entry_time DESC);

CREATE TABLE price_alerts (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    symbol       VARCHAR(16)   NOT NULL,
    direction    VARCHAR(8)    NOT NULL,
    price        NUMERIC(14,4) NOT NULL,
    active       BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    triggered_at TIMESTAMPTZ
);
CREATE INDEX idx_alerts_active ON price_alerts(active, symbol);

CREATE TABLE news_items (
    id            BIGSERIAL PRIMARY KEY,
    source        VARCHAR(64)   NOT NULL,
    title         TEXT          NOT NULL,
    url           VARCHAR(1024) NOT NULL UNIQUE,
    summary       TEXT,
    symbols       VARCHAR(512)  NOT NULL DEFAULT '',
    published_at  TIMESTAMPTZ   NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_news_published ON news_items(published_at DESC);

CREATE TABLE symbol_fundamentals (
    symbol              VARCHAR(16) PRIMARY KEY,
    cik                 BIGINT,
    company_name        VARCHAR(255),
    shares_outstanding  BIGINT,
    float_shares        BIGINT,
    source              VARCHAR(32),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
