-- Optional cost tracking per AI service: an admin / management key of the provider account (encrypted; it can read
-- the account's costs, which a normal API key cannot), a monthly budget, and for xAI the team ID.
ALTER TABLE user_ai_providers ADD COLUMN admin_key_enc TEXT;
ALTER TABLE user_ai_providers ADD COLUMN admin_key_hint VARCHAR(16);
ALTER TABLE user_ai_providers ADD COLUMN monthly_budget_cents INT;
ALTER TABLE user_ai_providers ADD COLUMN billing_account VARCHAR(64);

-- What the provider's billing API reported (USD cents): cost this calendar month (UTC), remaining prepaid credit (xAI)
ALTER TABLE ai_provider_usage ADD COLUMN cost_month_cents BIGINT;
ALTER TABLE ai_provider_usage ADD COLUMN credit_left_cents BIGINT;
ALTER TABLE ai_provider_usage ADD COLUMN cost_checked_at TIMESTAMPTZ;
ALTER TABLE ai_provider_usage ADD COLUMN cost_error TEXT;
