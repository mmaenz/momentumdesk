-- Each AI service can be shared with the other users: every user's rating run may then use it (one fair rotation over
-- all usable services, each within its own limits and its owner's daily limit; the owner pays). Ratings are always
-- shared now, so the instance switch AI_SHARED_RATINGS is gone. Existing services stay shared, as before.
ALTER TABLE user_ai_providers ADD COLUMN shared BOOLEAN NOT NULL DEFAULT true;
DELETE FROM system_settings WHERE name = 'AI_SHARED_RATINGS';
