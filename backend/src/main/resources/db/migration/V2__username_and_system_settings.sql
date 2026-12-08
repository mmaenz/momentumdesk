-- Login name, separate from the e-mail address.
ALTER TABLE users ADD COLUMN username VARCHAR(32);
UPDATE users SET username = lower(regexp_replace(split_part(email, '@', 1), '[^a-zA-Z0-9._-]', '', 'g'));
UPDATE users u SET username = u.username || '-' || u.id
 WHERE EXISTS (SELECT 1 FROM users v WHERE v.id <> u.id AND v.username = u.username);
ALTER TABLE users ALTER COLUMN username SET NOT NULL;
ALTER TABLE users ADD CONSTRAINT users_username_key UNIQUE (username);

-- Instance-wide settings editable by admins (market-data API keys). Secret values are AES-GCM encrypted.
CREATE TABLE system_settings (
    name        VARCHAR(64) PRIMARY KEY,
    value       TEXT        NOT NULL,
    secret      BOOLEAN     NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
