-- Discord notifications for positive news (notify/DiscordNotifier): one webhook for the whole instance (e.g. a news
-- channel on the team's Discord server), set by an administrator. The webhook URL is sealed with the master key.
CREATE TABLE discord_channel (
    id              SMALLINT      PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    webhook_enc     TEXT,
    webhook_hint    VARCHAR(16),
    enabled         BOOLEAN       NOT NULL DEFAULT false,
    -- 4 = positive and better, 5 = only very positive
    min_score       SMALLINT      NOT NULL DEFAULT 4 CHECK (min_score BETWEEN 4 AND 5),
    -- news published longer ago than this when it is rated (a backlog after downtime) is not sent
    max_age_minutes INT           NOT NULL DEFAULT 60 CHECK (max_age_minutes BETWEEN 5 AND 1440),
    -- optional price range in USD: at least one ticker inside it (unknown prices pass); NULL = no limit
    min_price       NUMERIC(14,4),
    max_price       NUMERIC(14,4),
    last_sent_at    TIMESTAMPTZ,
    last_error      TEXT,
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- news items already posted: each is sent once, even if it is rated again or by several users
CREATE TABLE discord_sent (
    news_id BIGINT      PRIMARY KEY REFERENCES news_items (id) ON DELETE CASCADE,
    sent_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
