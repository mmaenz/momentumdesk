-- Which adapter produced an item, what kind of item it is, and the release text for AI comprehension.
ALTER TABLE news_items ADD COLUMN source_id VARCHAR(32);
ALTER TABLE news_items ADD COLUMN kind VARCHAR(16) NOT NULL DEFAULT 'NEWS';
ALTER TABLE news_items ADD COLUMN body TEXT;

-- Per-user AI provider for news comprehension and rating. The API key is AES-GCM encrypted.
CREATE TABLE user_ai_settings (
    user_id       BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    provider      VARCHAR(16)  NOT NULL DEFAULT 'NONE',
    model         VARCHAR(100),
    api_key_enc   TEXT,
    api_key_hint  VARCHAR(16),
    base_url      VARCHAR(255),
    auto_rate     BOOLEAN      NOT NULL DEFAULT TRUE,
    scope         VARCHAR(16)  NOT NULL DEFAULT 'ALL_TAGGED',
    daily_limit   INT          NOT NULL DEFAULT 200,
    last_error    TEXT,
    last_error_at TIMESTAMPTZ,
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- One rating per user and news item (score 1 = very negative ... 5 = very positive). error is set when the
-- provider could not rate this item, so it is not retried forever.
CREATE TABLE news_ratings (
    id          BIGSERIAL PRIMARY KEY,
    news_id     BIGINT       NOT NULL REFERENCES news_items(id) ON DELETE CASCADE,
    user_id     BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    score       SMALLINT,
    catalyst    VARCHAR(32),
    summary     TEXT,
    error       TEXT,
    provider    VARCHAR(16)  NOT NULL,
    model       VARCHAR(100),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (news_id, user_id)
);
CREATE INDEX idx_news_ratings_user ON news_ratings(user_id, created_at DESC);
CREATE INDEX idx_news_tagged ON news_items(published_at DESC) WHERE symbols <> '';
