package dev.momentumdesk.market.recorder;

import dev.momentumdesk.market.MarketModels.Bar;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

/**
 * Recorded bars ({@code price_bars}) and the symbols being recorded ({@code recorded_symbols}). Expired bars are
 * deleted inside the database (V17): a trigger on every save, and {@link #purge()} hourly, both delete what is older
 * than the expiry in {@code price_recorder_retention}, which {@link #applyRetention} keeps at the admin's setting
 * ({@link RecorderSettings}). See {@link PriceRecorder}.
 */
@Singleton
public class PriceBarStore {
    /** A symbol being recorded: bars from before {@code since} up to {@code until}, stored up to {@code syncedUntil}. */
    public record Recording(String symbol, @Nullable Long newsId, Instant since, Instant until, @Nullable Instant syncedUntil) {}

    public static final String RECORDING = "RECORDING", RECORDED = "RECORDED";

    private final JdbcOperations jdbc;

    public PriceBarStore(JdbcOperations jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Starts or extends the recording of a symbol. A release earlier than the recorded range (e.g. rated late, after
     * downtime) restarts the backfill from its time.
     */
    @Transactional
    public void track(String symbol, @Nullable Long newsId, Instant since, Instant until) {
        jdbc.prepareStatement("""
                INSERT INTO recorded_symbols (symbol, news_id, since, until) VALUES (?, ?, ?, ?)
                ON CONFLICT (symbol) DO UPDATE SET
                    news_id = CASE WHEN EXCLUDED.until >= recorded_symbols.until THEN EXCLUDED.news_id ELSE recorded_symbols.news_id END,
                    synced_until = CASE WHEN EXCLUDED.since < recorded_symbols.since THEN NULL ELSE recorded_symbols.synced_until END,
                    since = LEAST(recorded_symbols.since, EXCLUDED.since),
                    until = GREATEST(recorded_symbols.until, EXCLUDED.until)""", ps -> {
            ps.setString(1, symbol);
            if (newsId == null) ps.setNull(2, Types.BIGINT);
            else ps.setLong(2, newsId);
            ps.setTimestamp(3, Timestamp.from(since));
            ps.setTimestamp(4, Timestamp.from(until));
            return ps.executeUpdate();
        });
        if (newsId != null) {
            jdbc.prepareStatement("""
                    INSERT INTO recording_news (news_id, symbol, until) VALUES (?, ?, ?)
                    ON CONFLICT (news_id, symbol) DO UPDATE SET until = GREATEST(recording_news.until, EXCLUDED.until)""", ps -> {
                ps.setLong(1, newsId);
                ps.setString(2, symbol);
                ps.setTimestamp(3, Timestamp.from(until));
                return ps.executeUpdate();
            });
        }
    }

    /** Recording state of news items: RECORDING while the item's 96 h window runs, else RECORDED; absent: none. */
    @Transactional(readOnly = true)
    public Map<Long, String> states(Collection<Long> newsIds) {
        if (newsIds.isEmpty()) return Map.of();
        return jdbc.prepareStatement(
                "SELECT news_id, bool_or(until > now()) FROM recording_news WHERE news_id = ANY (?) GROUP BY news_id", ps -> {
            ps.setArray(1, ps.getConnection().createArrayOf("bigint", newsIds.toArray()));
            Map<Long, String> out = new HashMap<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.put(rs.getLong(1), rs.getBoolean(2) ? RECORDING : RECORDED);
            }
            return out;
        });
    }

    /** Recordings that still have bars to fetch. */
    @Transactional(readOnly = true)
    public List<Recording> pending() {
        return jdbc.prepareStatement("""
                SELECT symbol, news_id, since, until, synced_until FROM recorded_symbols
                 WHERE synced_until IS NULL OR synced_until < until ORDER BY symbol""", ps -> {
            List<Recording> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long news = rs.getLong(2);
                    out.add(new Recording(rs.getString(1), rs.wasNull() ? null : news, instant(rs, 3), instant(rs, 4),
                            instant(rs, 5)));
                }
            }
            return out;
        });
    }

    /** All recordings fetch their bars again (from their start, as far as kept): after a timeframe change. */
    @Transactional
    public void resync() {
        jdbc.prepareStatement("UPDATE recorded_symbols SET synced_until = NULL", PreparedStatement::executeUpdate);
    }

    @Transactional
    public void synced(String symbol, Instant at) {
        jdbc.prepareStatement("UPDATE recorded_symbols SET synced_until = ? WHERE symbol = ?", ps -> {
            ps.setTimestamp(1, Timestamp.from(at));
            ps.setString(2, symbol);
            return ps.executeUpdate();
        });
    }

    /** Stores bars (a newer copy of a bar replaces the stored one); bars older than {@code keep} are skipped. */
    @Transactional
    public int save(String symbol, String timeframe, List<Bar> bars, Duration keep) {
        Instant oldest = Instant.now().minus(keep);
        List<Bar> kept = bars.stream().filter(b -> b.t() != null && b.t().isAfter(oldest)).toList();
        if (kept.isEmpty()) return 0;
        return jdbc.prepareStatement("""
                INSERT INTO price_bars (symbol, timeframe, t, o, h, l, c, v, vw) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (symbol, timeframe, t) DO UPDATE SET o = EXCLUDED.o, h = EXCLUDED.h, l = EXCLUDED.l, c = EXCLUDED.c,
                    v = EXCLUDED.v, vw = EXCLUDED.vw""", ps -> {
            for (Bar b : kept) {
                ps.setString(1, symbol);
                ps.setString(2, timeframe);
                ps.setTimestamp(3, Timestamp.from(b.t()));
                ps.setDouble(4, b.o());
                ps.setDouble(5, b.h());
                ps.setDouble(6, b.l());
                ps.setDouble(7, b.c());
                ps.setLong(8, b.v());
                ps.setDouble(9, b.vw());
                ps.addBatch();
            }
            ps.executeBatch();
            return kept.size();
        });
    }

    /** Recorded bars of a symbol in a timeframe before a point in time (all kept ones when null), oldest first. */
    @Transactional(readOnly = true)
    public List<Bar> bars(String symbol, String timeframe, @Nullable Instant before, Duration keep) {
        return jdbc.prepareStatement("""
                SELECT t, o, h, l, c, v, vw FROM price_bars
                 WHERE symbol = ? AND timeframe = ? AND t > ? AND t < ? ORDER BY t""", ps -> {
            ps.setString(1, symbol);
            ps.setString(2, timeframe);
            ps.setTimestamp(3, Timestamp.from(Instant.now().minus(keep)));
            ps.setTimestamp(4, Timestamp.from(before == null ? Instant.now().plusSeconds(60) : before));
            List<Bar> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Bar(instant(rs, 1), rs.getDouble(2), rs.getDouble(3), rs.getDouble(4), rs.getDouble(5),
                            rs.getLong(6), rs.getDouble(7)));
                }
            }
            return out;
        });
    }

    /** Deletes expired bars and recordings (the database function of V17); returns the number of bars deleted. */
    @Transactional
    public int purge() {
        return jdbc.prepareStatement("SELECT expire_recorded_prices()", ps -> {
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        });
    }

    /** Sets the expiry the database deletes by (trigger and {@link #purge()}). */
    @Transactional
    public void applyRetention(Duration keep) {
        jdbc.prepareStatement("UPDATE price_recorder_retention SET hours = ?", ps -> {
            ps.setInt(1, (int) Math.max(1, keep.toHours()));
            return ps.executeUpdate();
        });
    }

    /** What is stored: recordings still running, symbols and bars per timeframe. */
    public record Stats(int recording, int symbols, long bars, @Nullable Instant oldest) {}

    @Transactional(readOnly = true)
    public Stats stats(String timeframe) {
        int recording = jdbc.prepareStatement("SELECT count(*) FROM recorded_symbols WHERE until > now()", ps -> {
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        });
        return jdbc.prepareStatement("SELECT count(DISTINCT symbol), count(*), min(t) FROM price_bars WHERE timeframe = ?", ps -> {
            ps.setString(1, timeframe);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new Stats(recording, rs.getInt(1), rs.getLong(2), instant(rs, 3));
            }
        });
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp ts = rs.getTimestamp(col);
        return ts == null ? null : ts.toInstant();
    }
}
