package dev.momentumdesk.notify;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.sql.Types;

/** The single row of discord_channel, and which news items were posted. */
@Singleton
public class DiscordStore {
    private final JdbcOperations jdbc;

    public DiscordStore(JdbcOperations jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public DiscordSettings get() {
        return jdbc.prepareStatement("""
                SELECT webhook_enc, webhook_hint, enabled, min_score, max_age_minutes, min_price, max_price,
                       last_sent_at, last_error FROM discord_channel WHERE id = 1""", ps -> {
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return DiscordSettings.defaults();
                Timestamp sent = rs.getTimestamp(8);
                return new DiscordSettings(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getShort(4),
                        rs.getInt(5), rs.getBigDecimal(6), rs.getBigDecimal(7), sent == null ? null : sent.toInstant(),
                        rs.getString(9));
            }
        });
    }

    /** Stores the settings (not lastSentAt / lastError; a new webhook clears the last error). */
    @Transactional
    public DiscordSettings save(DiscordSettings s) {
        jdbc.prepareStatement("""
                INSERT INTO discord_channel (id, webhook_enc, webhook_hint, enabled, min_score, max_age_minutes,
                                             min_price, max_price)
                VALUES (1, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET webhook_enc = EXCLUDED.webhook_enc,
                    webhook_hint = EXCLUDED.webhook_hint, enabled = EXCLUDED.enabled, min_score = EXCLUDED.min_score,
                    max_age_minutes = EXCLUDED.max_age_minutes, min_price = EXCLUDED.min_price,
                    max_price = EXCLUDED.max_price, updated_at = now(),
                    last_error = CASE WHEN discord_channel.webhook_enc IS DISTINCT FROM EXCLUDED.webhook_enc
                                      THEN NULL ELSE discord_channel.last_error END""", ps -> {
            ps.setString(1, s.webhookEnc());
            ps.setString(2, s.webhookHint());
            ps.setBoolean(3, s.enabled());
            ps.setShort(4, (short) s.minScore());
            ps.setInt(5, s.maxAgeMinutes());
            if (s.minPrice() == null) ps.setNull(6, Types.NUMERIC); else ps.setBigDecimal(6, s.minPrice());
            if (s.maxPrice() == null) ps.setNull(7, Types.NUMERIC); else ps.setBigDecimal(7, s.maxPrice());
            return ps.executeUpdate();
        });
        return get();
    }

    /** Re-sealed webhook (key rotation). */
    @Transactional
    public void updateWebhook(String webhookEnc) {
        jdbc.prepareStatement("UPDATE discord_channel SET webhook_enc = ? WHERE id = 1", ps -> {
            ps.setString(1, webhookEnc);
            return ps.executeUpdate();
        });
    }

    /** Claims the item; false if it was posted (or claimed) before. */
    @Transactional
    public boolean claim(Long newsId) {
        return jdbc.prepareStatement("INSERT INTO discord_sent (news_id) VALUES (?) ON CONFLICT DO NOTHING", ps -> {
            ps.setLong(1, newsId);
            return ps.executeUpdate() == 1;
        });
    }

    /** Result of a send: error null = success. */
    @Transactional
    public void result(String error) {
        jdbc.prepareStatement(error == null
                ? "UPDATE discord_channel SET last_sent_at = now(), last_error = NULL WHERE id = 1"
                : "UPDATE discord_channel SET last_error = ? WHERE id = 1", ps -> {
            if (error != null) ps.setString(1, error.length() > 500 ? error.substring(0, 500) : error);
            return ps.executeUpdate();
        });
    }
}
