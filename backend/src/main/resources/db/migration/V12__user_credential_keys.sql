-- Per-user data key for broker credentials: random 256-bit key, encrypted with a key derived from the user's password
-- (PBKDF2, cred_salt) and then with the server's master key. Broker API keys can only be decrypted while the user is
-- signed in. An administrator password reset cannot recover it: the stored broker keys are deleted and
-- credentials_notice tells the user to enter them again.
ALTER TABLE users ADD COLUMN cred_salt TEXT;
ALTER TABLE users ADD COLUMN cred_key TEXT;
ALTER TABLE users ADD COLUMN credentials_notice BOOLEAN NOT NULL DEFAULT FALSE;
