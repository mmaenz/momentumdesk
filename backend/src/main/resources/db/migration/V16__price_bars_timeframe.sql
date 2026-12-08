-- Recorded prices in a timeframe the admin chooses (default 5 minutes) and kept as long as the admin chooses (default
-- 96 hours; PriceRecorder applies the setting to the retention policy at start and on change). Replaces
-- price_bars_1m (its bars are kept as timeframe 1Min).

CREATE TABLE price_bars (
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

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'timescaledb') THEN
        PERFORM create_hypertable('price_bars', 't', chunk_time_interval => INTERVAL '6 hours');
        PERFORM add_retention_policy('price_bars', drop_after => INTERVAL '96 hours',
                                     schedule_interval => INTERVAL '1 hour');
    END IF;
END
$$;

INSERT INTO price_bars (symbol, timeframe, t, o, h, l, c, v, vw)
SELECT symbol, '1Min', t, o, h, l, c, v, vw FROM price_bars_1m;

-- dropping the hypertable also removes its retention policy
DROP TABLE price_bars_1m;

-- recordings continue in the new default timeframe: fetch them again from their start
UPDATE recorded_symbols SET synced_until = NULL;
