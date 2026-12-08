-- Each news item has its own recording window: selecting an item ends its recording only, other items of the same
-- symbol keep theirs. A symbol is recorded until the last of its items' windows ends (recorded_symbols.until).
ALTER TABLE recording_news ADD COLUMN until TIMESTAMPTZ;
UPDATE recording_news rn SET until = n.published_at + INTERVAL '96 hours'
  FROM news_items n WHERE n.id = rn.news_id;
UPDATE recording_news SET until = now() WHERE until IS NULL;
ALTER TABLE recording_news ALTER COLUMN until SET NOT NULL;
