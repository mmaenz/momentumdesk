-- Back to plain PostgreSQL: price_bars becomes a normal table and expires through a trigger instead of a TimescaleDB
-- retention policy (the data is small: ~100k rows). Runs while TimescaleDB is still loaded (V18 then removes the
-- extension); afterwards the database image can be postgres:16-alpine again.

CREATE TABLE price_bars_plain (
    symbol    VARCHAR(10)      NOT NULL,
    timeframe VARCHAR(8)       NOT NULL,
    t         TIMESTAMPTZ      NOT NULL,
    o         DOUBLE PRECISION NOT NULL,
    h         DOUBLE PRECISION NOT NULL,
    l         DOUBLE PRECISION NOT NULL,
    c         DOUBLE PRECISION NOT NULL,
    v         BIGINT           NOT NULL,
    vw        DOUBLE PRECISION NOT NULL,
    PRIMARY KEY (symbol, timeframe, t)
);
INSERT INTO price_bars_plain SELECT symbol, timeframe, t, o, h, l, c, v, vw FROM price_bars;
-- (also removes the hypertable's chunks and retention job)
DROP TABLE price_bars;
ALTER TABLE price_bars_plain RENAME TO price_bars;
ALTER TABLE price_bars RENAME CONSTRAINT price_bars_plain_pkey TO price_bars_pkey;
CREATE INDEX price_bars_t_idx ON price_bars (t);

-- the extension itself is dropped by V18, outside a transaction (see there)

-- the expiry in effect (the admin's setting or PRICE_RECORDER_RETENTION_HOURS), kept up to date by the backend
CREATE TABLE price_recorder_retention (
    id    BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (id),
    hours INTEGER NOT NULL CHECK (hours > 0)
);
INSERT INTO price_recorder_retention (hours) VALUES (96);

-- deletes expired bars; cheap when there are none (one look at the oldest entry of price_bars_t_idx)
CREATE FUNCTION expire_price_bars() RETURNS INTEGER LANGUAGE plpgsql AS $$
DECLARE
    cutoff  TIMESTAMPTZ := now() - make_interval(hours => (SELECT hours FROM price_recorder_retention));
    deleted INTEGER := 0;
BEGIN
    IF EXISTS (SELECT 1 FROM price_bars WHERE t < cutoff) THEN
        DELETE FROM price_bars WHERE t < cutoff;
        GET DIAGNOSTICS deleted = ROW_COUNT;
    END IF;
    RETURN deleted;
END
$$;

-- expired bars and recordings; called hourly by the backend (PriceRecorder.purge)
CREATE FUNCTION expire_recorded_prices() RETURNS INTEGER LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM recorded_symbols
     WHERE until < now() - make_interval(hours => (SELECT hours FROM price_recorder_retention));
    RETURN expire_price_bars();
END
$$;

-- every save of bars also removes the expired ones
CREATE FUNCTION price_bars_expire_trigger() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    PERFORM expire_price_bars();
    RETURN NULL;
END
$$;

CREATE TRIGGER price_bars_expire AFTER INSERT ON price_bars
    FOR EACH STATEMENT EXECUTE FUNCTION price_bars_expire_trigger();
