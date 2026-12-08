-- Usage of each AI service, so free plans are used evenly and a used-up one is left out.
-- limit_period: the user's own limit (daily_limit) counts per DAY or per MONTH.
ALTER TABLE user_ai_providers ADD COLUMN limit_period VARCHAR(8) NOT NULL DEFAULT 'DAY';

-- What the provider reported: quota of its longest window from response headers (Brave: X-RateLimit-*, e.g. the
-- monthly quota), a daily free-tier limit named in a quota error (Gemini), and "used up until" after a quota or
-- credit error (exhausted_until; retried after that time).
CREATE TABLE ai_provider_usage (
    connection_id       BIGINT PRIMARY KEY REFERENCES user_ai_providers(id) ON DELETE CASCADE,
    quota_limit         INT,
    quota_remaining     INT,
    quota_window_s      BIGINT,
    quota_reset_at      TIMESTAMPTZ,
    learned_daily_limit INT,
    exhausted_until     TIMESTAMPTZ,
    exhausted_reason    TEXT,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
