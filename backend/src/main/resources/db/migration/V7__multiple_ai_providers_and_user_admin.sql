-- Users are managed only from the command line (setup.sh users). Added users and password resets set
-- must_change_password; token_version is part of every sign-in token and is raised on password change/reset,
-- which ends all of that user's sessions.
ALTER TABLE users ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN token_version INT NOT NULL DEFAULT 0;

-- Any number of AI services per user, used in turn (rotation) to stay within each service's usage limits.
CREATE TABLE user_ai_providers (
    id            BIGSERIAL PRIMARY KEY,
    user_id       BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider      VARCHAR(16)  NOT NULL,
    model         VARCHAR(100),
    api_key_enc   TEXT,
    api_key_hint  VARCHAR(16),
    base_url      VARCHAR(255),
    key_id        VARCHAR(128),
    region        VARCHAR(32),
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    position      INT          NOT NULL DEFAULT 0,
    daily_limit   INT,
    last_error    TEXT,
    last_error_at TIMESTAMPTZ,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX user_ai_providers_user ON user_ai_providers (user_id, position);

-- keep the AI service configured so far as the first entry
INSERT INTO user_ai_providers (user_id, provider, model, api_key_enc, api_key_hint, base_url, key_id, region, last_error, last_error_at)
SELECT user_id, provider, model, api_key_enc, api_key_hint, base_url, key_id, region, last_error, last_error_at
FROM user_ai_settings WHERE provider <> 'NONE';

ALTER TABLE user_ai_settings DROP COLUMN provider;
ALTER TABLE user_ai_settings DROP COLUMN model;
ALTER TABLE user_ai_settings DROP COLUMN api_key_enc;
ALTER TABLE user_ai_settings DROP COLUMN api_key_hint;
ALTER TABLE user_ai_settings DROP COLUMN base_url;
ALTER TABLE user_ai_settings DROP COLUMN key_id;
ALTER TABLE user_ai_settings DROP COLUMN region;
-- ROUND_ROBIN: spread requests over all services; FAILOVER: first service until it hits a limit, then the next
ALTER TABLE user_ai_settings ADD COLUMN rotation VARCHAR(16) NOT NULL DEFAULT 'ROUND_ROBIN';

-- which configured service produced a rating (per-service daily limits)
ALTER TABLE news_ratings ADD COLUMN ai_provider_id BIGINT REFERENCES user_ai_providers(id) ON DELETE SET NULL;
CREATE INDEX news_ratings_provider_day ON news_ratings (ai_provider_id, created_at);
