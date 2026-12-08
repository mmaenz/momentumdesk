-- Duplicate check now also matches copies whose sources tagged different tickers (Duplicates.sameStory): the
-- duplicate pass at startup (NewsService.keyStoredItems) checks the last 3 days again and merges such copies, so
-- they are not rated by the AI twice.
UPDATE news_items SET title_key = NULL WHERE published_at > now() - interval '3 days' AND title_key IS NOT NULL
   AND kind IN ('PRESS_RELEASE', 'NEWS');
