-- The same press release arrives from several sources (wire service, Benzinga, StockTitan, …) under different URLs.
-- title_key is the normalised headline (lower case, letters and digits only); items with the same key within a few
-- days and no conflicting tickers are one release, stored and AI-rated once. Filled by the application (also for
-- existing rows at startup, merging duplicates); null for halts and SEC filings.
ALTER TABLE news_items ADD COLUMN title_key VARCHAR(200);
CREATE INDEX news_items_title_key ON news_items (title_key text_pattern_ops, published_at);
