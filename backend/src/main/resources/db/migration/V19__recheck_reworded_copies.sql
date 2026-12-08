-- Reworded copies of one story from two sources (a release and Alpaca's version of it, Duplicates.rewrite) were
-- stored and rated twice: check the last 3 days again (NewsService.keyStoredItems merges them into the first copy).
UPDATE news_items SET title_key = NULL
 WHERE kind IN ('PRESS_RELEASE', 'NEWS') AND published_at > now() - INTERVAL '3 days';
