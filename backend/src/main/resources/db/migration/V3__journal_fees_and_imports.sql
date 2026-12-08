-- Commissions / regulatory fees per trade, and the origin of imported trades.
ALTER TABLE journal_entries ADD COLUMN fees NUMERIC(14,4) NOT NULL DEFAULT 0;
-- NULL = entered by hand, otherwise e.g. "ALPACA#3" (broker account 3)
ALTER TABLE journal_entries ADD COLUMN source VARCHAR(32);
-- identifies an imported round trip ("<opening fill id>><closing fill id>") so re-imports update instead of duplicating
ALTER TABLE journal_entries ADD COLUMN external_ref VARCHAR(160);
CREATE UNIQUE INDEX idx_journal_external ON journal_entries(user_id, source, external_ref) WHERE external_ref IS NOT NULL;
CREATE INDEX idx_journal_exit ON journal_entries(user_id, exit_time);
