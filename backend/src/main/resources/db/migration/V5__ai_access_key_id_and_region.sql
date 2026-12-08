-- Amazon Comprehend signs requests with an access key ID + secret (api_key_enc) in a region.
ALTER TABLE user_ai_settings ADD COLUMN key_id VARCHAR(128);
ALTER TABLE user_ai_settings ADD COLUMN region VARCHAR(32);
