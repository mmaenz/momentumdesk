package dev.momentumdesk.system;

import dev.momentumdesk.broker.CredentialCipher;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves API keys: value saved in the settings page (encrypted in system_settings) → environment variable → none.
 * Values are cached in memory; every change publishes {@link ApiKeysChanged}.
 */
@Singleton
public class ApiKeyService {

    @Serdeable
    public record KeyView(String name, String label, boolean secret, boolean configured, String hint, String source) {}

    private final SystemSettingRepository repo;
    private final CredentialCipher cipher;
    private final ApplicationEventPublisher<ApiKeysChanged> events;
    private final Map<ApiKey, String> env = new EnumMap<>(ApiKey.class);
    private final Map<ApiKey, String> stored = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    public ApiKeyService(SystemSettingRepository repo, CredentialCipher cipher, ApplicationEventPublisher<ApiKeysChanged> events,
                         @Value("${app.market.alpaca-key:}") String alpacaKey,
                         @Value("${app.market.alpaca-secret:}") String alpacaSecret,
                         @Value("${app.fundamentals.fmp-key:}") String fmpKey,
                         @Value("${app.fundamentals.finnhub-key:}") String finnhubKey,
                         @Value("${app.fundamentals.sec-user-agent:}") String secUserAgent) {
        this.repo = repo;
        this.cipher = cipher;
        this.events = events;
        env.put(ApiKey.ALPACA_DATA_KEY, alpacaKey);
        env.put(ApiKey.ALPACA_DATA_SECRET, alpacaSecret);
        env.put(ApiKey.FMP_API_KEY, fmpKey);
        env.put(ApiKey.FINNHUB_API_KEY, finnhubKey);
        env.put(ApiKey.SEC_USER_AGENT, secUserAgent);
    }

    private void ensureLoaded() {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            for (SystemSetting s : repo.findAll()) {
                try {
                    ApiKey k = ApiKey.valueOf(s.name());
                    stored.put(k, s.secret() ? cipher.decrypt(s.value(), aad(k)) : s.value());
                } catch (IllegalArgumentException ignored) {
                    // unknown legacy setting
                }
            }
            loaded = true;
        }
    }

    /** Associated data binding an encrypted value to its setting. */
    public static String aad(ApiKey k) {
        return "system:" + k.name();
    }

    /** Current value or null. */
    public String get(ApiKey key) {
        ensureLoaded();
        String v = stored.get(key);
        if (v == null || v.isBlank()) v = env.get(key);
        return v == null || v.isBlank() ? null : v;
    }

    public boolean alpacaConfigured() {
        return get(ApiKey.ALPACA_DATA_KEY) != null && get(ApiKey.ALPACA_DATA_SECRET) != null;
    }

    public String secUserAgent() {
        String ua = get(ApiKey.SEC_USER_AGENT);
        return ua == null ? "MomentumDesk admin@example.com" : ua;
    }

    /** Saves values; blank or null removes the stored value (the environment fallback applies again). */
    public void update(Map<ApiKey, String> values) {
        ensureLoaded();
        Set<ApiKey> changed = EnumSet.noneOf(ApiKey.class);
        values.forEach((k, raw) -> {
            String v = raw == null ? null : raw.trim();
            if (v == null || v.isEmpty()) {
                if (stored.remove(k) != null) {
                    repo.deleteById(k.name());
                    changed.add(k);
                }
                return;
            }
            if (v.equals(stored.get(k))) return;
            SystemSetting s = new SystemSetting(k.name(), k.secret ? cipher.encrypt(v, aad(k)) : v, k.secret, Instant.now());
            if (repo.existsById(k.name())) repo.update(s); else repo.save(s);
            stored.put(k, v);
            changed.add(k);
        });
        if (!changed.isEmpty()) events.publishEvent(new ApiKeysChanged(changed));
    }

    public List<KeyView> views() {
        ensureLoaded();
        List<KeyView> out = new ArrayList<>();
        for (ApiKey k : ApiKey.values()) {
            String s = stored.get(k);
            String e = env.get(k);
            String source = s != null && !s.isBlank() ? "settings" : e != null && !e.isBlank() ? "environment" : null;
            String v = get(k);
            String hint = v == null ? null : k.secret ? "…" + v.substring(Math.max(0, v.length() - 4)) : v;
            out.add(new KeyView(k.name(), k.label, k.secret, v != null, hint, source));
        }
        return out;
    }
}
