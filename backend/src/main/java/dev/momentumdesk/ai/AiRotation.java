package dev.momentumdesk.ai;

import dev.momentumdesk.system.SystemSetting;
import dev.momentumdesk.system.SystemSettingRepository;
import jakarta.inject.Singleton;

import java.time.Instant;
import java.util.Set;

/**
 * Instance setting (admin): how the rating runs pick among all usable AI services (the user's own and those other users
 * share). ROUND_ROBIN (default): one fair rotation over all of them, weighted by each service's remaining quota.
 * FAILOVER: the user's own services first, then the shared ones, each until it is limited.
 */
@Singleton
public class AiRotation {
    static final String KEY = "AI_ROTATION";
    public static final String ROUND_ROBIN = UserAiSettings.ROUND_ROBIN;
    public static final String FAILOVER = UserAiSettings.FAILOVER;
    public static final Set<String> MODES = Set.of(ROUND_ROBIN, FAILOVER);

    private final SystemSettingRepository repo;
    private volatile String mode;

    public AiRotation(SystemSettingRepository repo) {
        this.repo = repo;
    }

    public String mode() {
        String m = mode;
        if (m == null) {
            m = repo.findById(KEY).map(SystemSetting::value).filter(MODES::contains).orElse(ROUND_ROBIN);
            mode = m;
        }
        return m;
    }

    public boolean roundRobin() {
        return ROUND_ROBIN.equals(mode());
    }

    public synchronized void set(String m) {
        if (!MODES.contains(m)) throw new IllegalArgumentException("rotation must be ROUND_ROBIN or FAILOVER");
        SystemSetting s = new SystemSetting(KEY, m, false, Instant.now());
        if (repo.existsById(KEY)) repo.update(s); else repo.save(s);
        mode = m;
    }
}
