-- Shared AI ratings (admin setting AI_SHARED_RATINGS, on by default): every news item is analysed once and the
-- rating is shown to everyone. Such a rating has user_id NULL (at most one per item); rated_by is the user whose AI
-- service produced and paid for it (daily limits count rated_by). A user's own rating (user_id set, e.g. "AI rate"
-- on an item that already has a shared rating) overrides the shared one for that user only.
ALTER TABLE news_ratings ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE news_ratings ADD COLUMN rated_by BIGINT REFERENCES users(id) ON DELETE SET NULL;
UPDATE news_ratings SET rated_by = user_id;
CREATE UNIQUE INDEX news_ratings_shared ON news_ratings (news_id) WHERE user_id IS NULL;
CREATE INDEX news_ratings_rated_by ON news_ratings (rated_by, created_at);
CREATE INDEX news_ratings_news ON news_ratings (news_id);

-- existing ratings: the earliest successful one of each item becomes the shared one
UPDATE news_ratings SET user_id = NULL
WHERE id IN (SELECT DISTINCT ON (news_id) id FROM news_ratings WHERE score IS NOT NULL ORDER BY news_id, created_at, id);
