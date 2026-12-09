package dev.momentumdesk.ai;

import dev.momentumdesk.broker.CredentialCipher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;

/**
 * A user's AI rating settings and their AI services ({@link AiConnection}). Keys are stored AES-GCM encrypted.
 * Also used by the setup command.
 */
@Singleton
public class AiSettingsStore {
    private static final String MODEL_PATTERN = "[A-Za-z0-9._:/@+~-]{1,100}";
    private static final String AWS_KEY_ID = "[A-Z0-9]{16,128}";
    public static final int MAX_CONNECTIONS = 12;

    /** General settings; null keeps the current value. */
    @Serdeable
    public record SettingsUpdate(@Nullable Boolean autoRate, @Nullable String scope, @Nullable Integer dailyLimit) {}

    /**
     * One AI service. apiKey: null keeps the stored key (only while the provider stays the same), "" removes it.
     * dailyLimit: 0 or null = no own limit. adminKey (cost tracking): null keeps, "" removes. monthlyBudget: USD, 0
     * removes, null keeps. billingAccount: xAI team ID, "" removes.
     */
    @Serdeable
    public record ConnectionUpdate(String provider, @Nullable String model, @Nullable String apiKey, @Nullable String baseUrl,
                                   @Nullable String keyId, @Nullable String region, @Nullable Boolean enabled,
                                   @Nullable Integer dailyLimit, @Nullable String limitPeriod,
                                   @Nullable String adminKey, @Nullable Double monthlyBudget, @Nullable String billingAccount,
                                   @Nullable Boolean shared) {
        @io.micronaut.core.annotation.Creator
        public ConnectionUpdate {}

        /** Without cost tracking fields (setup, tests): they keep their values. */
        public ConnectionUpdate(String provider, @Nullable String model, @Nullable String apiKey, @Nullable String baseUrl,
                                @Nullable String keyId, @Nullable String region, @Nullable Boolean enabled,
                                @Nullable Integer dailyLimit, @Nullable String limitPeriod) {
            this(provider, model, apiKey, baseUrl, keyId, region, enabled, dailyLimit, limitPeriod, null, null, null, null);
        }
    }

    private final UserAiSettingsRepository settingsRepo;
    private final AiConnectionRepository connections;
    private final CredentialCipher cipher;

    public AiSettingsStore(UserAiSettingsRepository settingsRepo, AiConnectionRepository connections, CredentialCipher cipher) {
        this.settingsRepo = settingsRepo;
        this.connections = connections;
        this.cipher = cipher;
    }

    /**
     * Associated data binding an encrypted AI key to its owner and provider (a stored key is dropped when the provider
     * changes, so the provider is stable for the key's lifetime). AI keys use the server key, not the user's key: the
     * automatic rating sweep runs while the user is signed out.
     */
    public static String aad(Long userId, String provider, String field) {
        return "ai:" + userId + ":" + provider + ":" + field;
    }

    public UserAiSettings get(Long userId) {
        return settingsRepo.findById(userId).orElseGet(() -> UserAiSettings.defaults(userId));
    }

    public List<AiConnection> connections(Long userId) {
        return connections.findByUserIdOrderByPositionAndId(userId);
    }

    /**
     * The services a rating run for this user may use: the user's own (in their order), then the enabled ones other
     * users share (by owner, in the owner's order).
     */
    public List<AiConnection> usable(Long userId) {
        List<AiConnection> out = new ArrayList<>(connections(userId));
        out.addAll(connections.findBySharedAndEnabledAndUserIdNotEqualOrderByUserIdAndPositionAndId(true, true, userId));
        return out;
    }

    /** All enabled shared services (to show who shares which AI). */
    public List<AiConnection> shared() {
        return connections.findBySharedAndEnabledOrderByUserIdAndPositionAndId(true, true);
    }

    public AiConnection connection(Long userId, Long id) {
        return connections.findByIdAndUserId(id, userId).orElseThrow(() -> new NoSuchElementException("AI service not found"));
    }

    /** The decrypted admin / management key for cost tracking, or null. */
    public String adminKey(AiConnection c) {
        return c.adminKeyEnc() == null ? null : cipher.decrypt(c.adminKeyEnc(), aad(c.userId(), c.provider(), "admin"));
    }

    public RatingClient.Config config(AiConnection c) {
        String key = c.apiKeyEnc() == null ? null : cipher.decrypt(c.apiKeyEnc(), aad(c.userId(), c.provider(), "api"));
        return new RatingClient.Config(c.providerEnum(), c.effectiveModel(), key, c.baseUrl(), c.keyId(), c.region());
    }

    /**
     * Config for listing models: the key typed into the form, or else the stored key of the service being edited
     * (only if it is for the same provider: a key is never sent to another provider).
     */
    public RatingClient.Config probeConfig(Long userId, String provider, @Nullable String apiKey, @Nullable Long connectionId) {
        AiProvider p = AiProvider.parse(provider);
        if (p == AiProvider.NONE || p == AiProvider.LOCAL || p == AiProvider.COMPREHEND) {
            throw new IllegalArgumentException("no model list for " + p.label);
        }
        String key = apiKey == null || apiKey.isBlank() ? null : apiKey.strip();
        if (key == null && connectionId != null) {
            AiConnection c = connection(userId, connectionId);
            if (c.providerEnum() == p && c.apiKeyEnc() != null) key = cipher.decrypt(c.apiKeyEnc(), aad(c.userId(), c.provider(), "api"));
        }
        if (key == null && p != AiProvider.BRAVE) throw new IllegalArgumentException("enter the API key first");
        if (key != null && key.length() > 400) throw new IllegalArgumentException("API key is too long");
        return new RatingClient.Config(p, p.defaultModel, key, null, null, null);
    }

    // --- general settings -------------------------------------------------------------------------------------------

    public static List<String> validate(SettingsUpdate u) {
        List<String> errors = new ArrayList<>();
        if (u.dailyLimit() != null && (u.dailyLimit() < 1 || u.dailyLimit() > 5000)) errors.add("daily limit must be 1-5000");
        if (u.scope() != null && !u.scope().equals(UserAiSettings.ALL_TAGGED) && !u.scope().equals(UserAiSettings.MY_SYMBOLS)) {
            errors.add("scope must be ALL_TAGGED or MY_SYMBOLS");
        }
        return errors;
    }

    public UserAiSettings saveSettings(Long userId, SettingsUpdate u) {
        List<String> errors = validate(u);
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("; ", errors));
        UserAiSettings cur = get(userId);
        UserAiSettings s = new UserAiSettings(userId,
                u.autoRate() == null ? cur.autoRate() : u.autoRate(),
                u.scope() == null ? cur.scope() : u.scope(),
                u.dailyLimit() == null ? cur.dailyLimit() : u.dailyLimit(),
                cur.rotation(), // unused: the rotation is an instance setting (AiRotation)
                null, null, Instant.now());
        return settingsRepo.existsById(userId) ? settingsRepo.update(s) : settingsRepo.save(s);
    }

    public void recordError(Long userId, @Nullable String error) {
        settingsRepo.findById(userId).ifPresent(cur -> {
            if (!java.util.Objects.equals(cur.lastError(), error)) settingsRepo.update(cur.withError(error));
        });
    }

    // --- AI services -------------------------------------------------------------------------------------------------

    /** current: the connection being edited, or null for a new one. */
    public static List<String> validate(ConnectionUpdate u, @Nullable AiConnection current) {
        List<String> errors = new ArrayList<>();
        AiProvider p;
        try {
            p = AiProvider.parse(u.provider());
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
        if (p == AiProvider.NONE) return List.of("choose an AI service");
        boolean sameProvider = current != null && current.providerEnum() == p;
        if (u.model() != null && !u.model().isBlank() && !u.model().strip().matches(MODEL_PATTERN)) {
            errors.add("model name contains invalid characters");
        }
        if (p.needsKey) {
            boolean hasKey = u.apiKey() != null ? !u.apiKey().isBlank() : sameProvider && current.apiKeyEnc() != null;
            if (!hasKey) errors.add(p.label + " needs an API key");
        }
        if (u.apiKey() != null && u.apiKey().length() > 400) errors.add("API key is too long");
        if (p.usesAwsCredentials()) {
            String id = u.keyId() != null ? u.keyId().strip().toUpperCase(Locale.ROOT) : sameProvider ? current.keyId() : null;
            if (id == null || !id.matches(AWS_KEY_ID)) errors.add("AWS access key ID is missing or invalid (e.g. AKIA…)");
            String region = u.region() == null || u.region().isBlank() ? AiProvider.DEFAULT_AWS_REGION : u.region().strip();
            if (!AiProvider.AWS_REGIONS.contains(region)) errors.add("Amazon Comprehend is not offered in region " + region);
        }
        if (p.usesBaseUrl && u.baseUrl() != null && !u.baseUrl().isBlank()) {
            try {
                URI uri = URI.create(u.baseUrl().strip());
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
                if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) errors.add("base URL must be http(s)://host[:port]/…");
            } catch (IllegalArgumentException e) {
                errors.add("base URL is invalid");
            }
        }
        if (u.dailyLimit() != null && (u.dailyLimit() < 0 || u.dailyLimit() > 1_000_000)) errors.add("limit of a service must be 0-1000000");
        if (u.adminKey() != null && !u.adminKey().isBlank()) {
            if (!p.hasBillingApi()) errors.add(p.label + " has no cost API for an admin key");
            if (u.adminKey().length() > 400) errors.add("admin key is too long");
        }
        if (u.monthlyBudget() != null && (u.monthlyBudget() < 0 || u.monthlyBudget() > 1_000_000)) {
            errors.add("monthly budget must be 0-1000000 USD");
        }
        if (u.billingAccount() != null && !u.billingAccount().isBlank() && !u.billingAccount().strip().matches("[A-Za-z0-9-]{1,64}")) {
            errors.add("team ID may only contain letters, digits and -");
        }
        if (u.limitPeriod() != null && !u.limitPeriod().equals(AiConnection.DAY) && !u.limitPeriod().equals(AiConnection.MONTH)) {
            errors.add("limit period must be DAY or MONTH");
        }
        return errors;
    }

    /** Adds (id == null) or updates a service. Throws IllegalArgumentException with all problems. */
    public AiConnection saveConnection(Long userId, @Nullable Long id, ConnectionUpdate u) {
        AiConnection cur = id == null ? null : connection(userId, id);
        List<String> errors = validate(u, cur);
        List<AiConnection> all = connections(userId);
        if (cur == null && all.size() >= MAX_CONNECTIONS) errors.add("at most " + MAX_CONNECTIONS + " AI services");
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("; ", errors));

        AiProvider p = AiProvider.parse(u.provider());
        boolean sameProvider = cur != null && cur.providerEnum() == p;
        String keyEnc = sameProvider ? cur.apiKeyEnc() : null; // never send one provider's key to another provider or server
        String hint = sameProvider ? cur.apiKeyHint() : null;
        if (u.apiKey() != null) {
            String k = u.apiKey().strip();
            keyEnc = k.isEmpty() ? null : cipher.encrypt(k, aad(userId, p.name(), "api"));
            hint = k.isEmpty() ? null : "…" + k.substring(Math.max(0, k.length() - 4));
        }
        String model = u.model() == null || u.model().isBlank() || u.model().strip().equals(p.defaultModel) ? null : u.model().strip();
        String keyId = p.usesAwsCredentials()
                ? (u.keyId() != null ? u.keyId().strip().toUpperCase(Locale.ROOT) : sameProvider ? cur.keyId() : null) : null;
        String region = p.usesAwsCredentials()
                ? (u.region() != null && !u.region().isBlank() ? u.region().strip()
                : sameProvider && cur.region() != null ? cur.region() : AiProvider.DEFAULT_AWS_REGION)
                : null;
        String baseUrl = p.usesBaseUrl ? (u.baseUrl() == null || u.baseUrl().isBlank() ? AiProvider.DEFAULT_LOCAL_URL : u.baseUrl().strip()) : null;
        boolean enabled = u.enabled() != null ? u.enabled() : cur == null || cur.enabled();
        boolean shared = u.shared() != null ? u.shared() : cur == null || cur.shared();
        Integer limit = u.dailyLimit() == null ? (cur == null ? null : cur.dailyLimit()) : u.dailyLimit() == 0 ? null : u.dailyLimit();
        // cost tracking: admin key only for the same provider (like the API key)
        String adminEnc = sameProvider ? cur.adminKeyEnc() : null;
        String adminHint = sameProvider ? cur.adminKeyHint() : null;
        if (u.adminKey() != null) {
            String k = u.adminKey().strip();
            adminEnc = k.isEmpty() ? null : cipher.encrypt(k, aad(userId, p.name(), "admin"));
            adminHint = k.isEmpty() ? null : "…" + k.substring(Math.max(0, k.length() - 4));
        }
        if (!p.hasBillingApi()) {
            adminEnc = null;
            adminHint = null;
        }
        Integer budget = u.monthlyBudget() == null ? (sameProvider ? cur.monthlyBudgetCents() : null)
                : u.monthlyBudget() == 0 ? null : (int) Math.round(u.monthlyBudget() * 100);
        String account = u.billingAccount() == null ? (sameProvider ? cur.billingAccount() : null)
                : u.billingAccount().isBlank() ? null : u.billingAccount().strip();
        if (p != AiProvider.GROK) account = null;
        String period = u.limitPeriod() != null ? u.limitPeriod() : cur != null ? cur.limitPeriod() : AiConnection.DAY;
        int position = cur != null ? cur.position() : all.stream().mapToInt(AiConnection::position).max().orElse(-1) + 1;

        if (!settingsRepo.existsById(userId)) settingsRepo.save(UserAiSettings.defaults(userId));
        AiConnection c = new AiConnection(id, userId, p.name(), model, keyEnc, hint, baseUrl, keyId, region, enabled, position,
                limit, period, adminEnc, adminHint, budget, account, null, null, cur == null ? null : cur.createdAt(), shared);
        return cur == null ? connections.save(c) : connections.update(c);
    }

    public void deleteConnection(Long userId, Long id) {
        connections.delete(connection(userId, id));
    }

    /** Moves a service one place up (-1) or down (+1) in the order used for failover / rotation. */
    public void move(Long userId, Long id, int direction) {
        List<AiConnection> all = new ArrayList<>(connections(userId));
        int i = -1;
        for (int k = 0; k < all.size(); k++) if (all.get(k).id().equals(id)) i = k;
        if (i < 0) throw new NoSuchElementException("AI service not found");
        int j = i + Integer.signum(direction);
        if (j < 0 || j >= all.size()) return;
        AiConnection a = all.get(i);
        all.set(i, all.get(j));
        all.set(j, a);
        for (int k = 0; k < all.size(); k++) {
            if (all.get(k).position() != k) connections.update(all.get(k).withPosition(k));
        }
    }

    public void recordError(AiConnection c, @Nullable String error) {
        connections.findById(c.id()).ifPresent(cur -> {
            if (!java.util.Objects.equals(cur.lastError(), error)) connections.update(cur.withError(error));
        });
    }
}
