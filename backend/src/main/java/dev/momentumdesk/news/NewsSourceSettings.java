package dev.momentumdesk.news;

import dev.momentumdesk.system.SystemSetting;
import dev.momentumdesk.system.SystemSettingRepository;
import jakarta.inject.Singleton;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Admin choice of disabled news adapters, stored as a comma list in system_settings. */
@Singleton
public class NewsSourceSettings {
    static final String KEY = "NEWS_SOURCES_DISABLED";
    private final SystemSettingRepository repo;
    private volatile Set<String> disabled;

    public NewsSourceSettings(SystemSettingRepository repo) {
        this.repo = repo;
    }

    public Set<String> disabled() {
        Set<String> d = disabled;
        if (d == null) {
            d = repo.findById(KEY).map(s -> parse(s.value())).orElse(Set.of());
            disabled = d;
        }
        return d;
    }

    public synchronized void setEnabled(String id, boolean enabled) {
        Set<String> d = new TreeSet<>(disabled());
        if (enabled) d.remove(id); else d.add(id);
        SystemSetting s = new SystemSetting(KEY, String.join(",", d), false, Instant.now());
        if (repo.existsById(KEY)) repo.update(s); else repo.save(s);
        disabled = Set.copyOf(d);
    }

    static Set<String> parse(String v) {
        return v == null ? Set.of() : Arrays.stream(v.split(",")).map(String::strip).filter(x -> !x.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
