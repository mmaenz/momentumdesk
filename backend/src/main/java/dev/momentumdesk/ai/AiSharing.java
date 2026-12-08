package dev.momentumdesk.ai;

import dev.momentumdesk.system.SystemSetting;
import dev.momentumdesk.system.SystemSettingRepository;
import jakarta.inject.Singleton;

import java.time.Instant;

/**
 * Instance setting (admin): share AI ratings. On (default): each news item is rated once, by the first user whose
 * AI gets to it, and everyone sees that rating. Off: every user's AI rates the items for that user only.
 */
@Singleton
public class AiSharing {
    static final String KEY = "AI_SHARED_RATINGS";
    private final SystemSettingRepository repo;
    private volatile Boolean enabled;

    public AiSharing(SystemSettingRepository repo) {
        this.repo = repo;
    }

    public boolean enabled() {
        Boolean e = enabled;
        if (e == null) {
            e = repo.findById(KEY).map(s -> !"false".equalsIgnoreCase(s.value())).orElse(true);
            enabled = e;
        }
        return e;
    }

    public synchronized void set(boolean on) {
        SystemSetting s = new SystemSetting(KEY, String.valueOf(on), false, Instant.now());
        if (repo.existsById(KEY)) repo.update(s); else repo.save(s);
        enabled = on;
    }
}
