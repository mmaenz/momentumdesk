-- 1-minute prices of symbols with a fresh press release rated neutral or better (PriceRecorder), kept 72 hours so
-- the chart can show what happened before anyone was signed in.

CREATE TABLE recorded_symbols (
    symbol       VARCHAR(10) PRIMARY KEY,
    -- the release that started (or last extended) the recording
    news_id      BIGINT,
    -- release time: bars are stored from a while before it
    since        TIMESTAMPTZ NOT NULL,
    -- recording ends here
    until        TIMESTAMPTZ NOT NULL,
    -- bars are stored up to here (null: not fetched yet)
    synced_until TIMESTAMPTZ
);

CREATE TABLE price_bars_1m (
    symbol VARCHAR(10)      NOT NULL,
    t      TIMESTAMPTZ      NOT NULL,
    o      DOUBLE PRECISION NOT NULL,
    h      DOUBLE PRECISION NOT NULL,
    l      DOUBLE PRECISION NOT NULL,
    c      DOUBLE PRECISION NOT NULL,
    v      BIGINT           NOT NULL,
    vw     DOUBLE PRECISION NOT NULL,
    PRIMARY KEY (symbol, t)
);

-- TimescaleDB (the database image of docker-compose): a hypertable in 6-hour chunks, whole chunks dropped once
-- older than 72 hours. Without the extension (a plain PostgreSQL, e.g. for development) the table stays a normal
-- one and PriceBarStore deletes old rows itself.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'timescaledb') THEN
        CREATE EXTENSION IF NOT EXISTS timescaledb;
        PERFORM create_hypertable('price_bars_1m', 't', chunk_time_interval => INTERVAL '6 hours');
        PERFORM add_retention_policy('price_bars_1m', drop_after => INTERVAL '72 hours',
                                     schedule_interval => INTERVAL '1 hour');
    ELSE
        RAISE NOTICE 'timescaledb not available: price_bars_1m is a plain table, expired by the application';
    END IF;
END
$$;
