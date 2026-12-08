-- Currency for money amounts in the UI, journal and tax report (prices stay in USD). Default: euro.
ALTER TABLE user_settings ADD COLUMN currency VARCHAR(3) NOT NULL DEFAULT 'EUR';
