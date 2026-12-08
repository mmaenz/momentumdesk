-- Which news items started (or extended) a recording: the news feed marks them (recording / recorded) and selecting
-- one stops its recording. Rows go with the item or the recording.
CREATE TABLE recording_news (
    news_id BIGINT      NOT NULL REFERENCES news_items (id) ON DELETE CASCADE,
    symbol  VARCHAR(10) NOT NULL REFERENCES recorded_symbols (symbol) ON DELETE CASCADE,
    PRIMARY KEY (news_id, symbol)
);
CREATE INDEX recording_news_symbol_idx ON recording_news (symbol);

INSERT INTO recording_news (news_id, symbol)
SELECT r.news_id, r.symbol FROM recorded_symbols r
 WHERE r.news_id IS NOT NULL AND EXISTS (SELECT 1 FROM news_items n WHERE n.id = r.news_id)
ON CONFLICT DO NOTHING;

-- recordings now last 96 hours (PRICE_RECORDER_HOURS); the running ones too
UPDATE recorded_symbols SET until = since + INTERVAL '96 hours' WHERE until > now();
