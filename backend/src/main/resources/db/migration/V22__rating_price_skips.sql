-- News items the automatic AI rating left out for a user because every ticker's price was outside the user's scanner
-- price range (+-10 %, RatingPriceFilter). Kept so the sweep doesn't fetch them again; go with the item or the user.
CREATE TABLE news_rating_skips (
    news_id    BIGINT        NOT NULL REFERENCES news_items (id) ON DELETE CASCADE,
    user_id    BIGINT        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    symbol     VARCHAR(16)   NOT NULL,
    price      NUMERIC(14,4) NOT NULL,
    created_at TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (news_id, user_id)
);
