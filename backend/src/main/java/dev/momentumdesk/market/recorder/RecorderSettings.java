package dev.momentumdesk.market.recorder;

import dev.momentumdesk.common.ApiException;
import dev.momentumdesk.system.SystemSetting;
import dev.momentumdesk.system.SystemSettingRepository;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Instance settings (admin) of the price recorder: the timeframe of the stored bars and how long they are kept.
 * Defaults come from PRICE_RECORDER_TIMEFRAME / PRICE_RECORDER_RETENTION_HOURS; a value saved by an admin wins.
 */
@Singleton
public class RecorderSettings {
    static final String TIMEFRAME = "PRICE_RECORDER_TIMEFRAME";
    static final String RETENTION = "PRICE_RECORDER_RETENTION_HOURS";
    public static final List<String> TIMEFRAMES = List.of("1Min", "5Min", "15Min");
    static final Map<String, Duration> LENGTH = Map.of("1Min", Duration.ofMinutes(1), "5Min", Duration.ofMinutes(5),
            "15Min", Duration.ofMinutes(15));
    public static final int MIN_HOURS = 1, MAX_HOURS = 720;

    private final SystemSettingRepository repo;
    private final PriceBarStore store;
    private final String defaultTimeframe;
    private final int defaultHours;
    private volatile String timeframe;
    private volatile Integer hours;

    public RecorderSettings(SystemSettingRepository repo, PriceBarStore store,
                            @Value("${app.recorder.timeframe:5Min}") String defaultTimeframe,
                            @Value("${app.recorder.retention-hours:100}") int defaultHours) {
        this.repo = repo;
        this.store = store;
        this.defaultTimeframe = TIMEFRAMES.contains(defaultTimeframe) ? defaultTimeframe : "5Min";
        this.defaultHours = Math.clamp(defaultHours, MIN_HOURS, MAX_HOURS);
    }

    /** Timeframe of the stored bars: 1Min, 5Min or 15Min. */
    public String timeframe() {
        String t = timeframe;
        if (t == null) {
            t = repo.findById(TIMEFRAME).map(SystemSetting::value).filter(TIMEFRAMES::contains).orElse(defaultTimeframe);
            timeframe = t;
        }
        return t;
    }

    public Duration barLength() {
        return LENGTH.get(timeframe());
    }

    /** How long stored bars are kept. */
    public Duration retention() {
        Integer h = hours;
        if (h == null) {
            h = repo.findById(RETENTION).map(s -> parse(s.value())).orElse(defaultHours);
            hours = h;
        }
        return Duration.ofHours(h);
    }

    private int parse(String v) {
        try {
            return Math.clamp(Integer.parseInt(v.trim()), MIN_HOURS, MAX_HOURS);
        } catch (RuntimeException e) {
            return defaultHours;
        }
    }

    /**
     * Saves both settings: a new expiry applies to the database's deletion right away; a new timeframe makes the running
     * recordings fetch their bars again in it (bars stored in the old one stay until they expire).
     */
    public synchronized void set(String newTimeframe, int newHours) {
        if (!TIMEFRAMES.contains(newTimeframe)) throw ApiException.badRequest("Timeframe must be one of " + TIMEFRAMES);
        if (newHours < MIN_HOURS || newHours > MAX_HOURS) {
            throw ApiException.badRequest("Expiry must be between " + MIN_HOURS + " and " + MAX_HOURS + " hours");
        }
        boolean timeframeChanged = !newTimeframe.equals(timeframe());
        boolean hoursChanged = newHours != retention().toHours();
        save(TIMEFRAME, newTimeframe);
        save(RETENTION, String.valueOf(newHours));
        timeframe = newTimeframe;
        hours = newHours;
        if (hoursChanged) store.applyRetention(Duration.ofHours(newHours));
        if (timeframeChanged) store.resync();
    }

    private void save(String name, String value) {
        SystemSetting s = new SystemSetting(name, value, false, Instant.now());
        if (repo.existsById(name)) repo.update(s);
        else repo.save(s);
    }
}
