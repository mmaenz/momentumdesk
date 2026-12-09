package dev.momentumdesk.system;

import dev.momentumdesk.ai.AiProvider;
import dev.momentumdesk.ai.AiSettingsStore;
import dev.momentumdesk.auth.PasswordHasher;
import dev.momentumdesk.auth.User;
import dev.momentumdesk.auth.UserRepository;
import dev.momentumdesk.broker.BrokerAccount;
import dev.momentumdesk.broker.BrokerAccountRepository;
import dev.momentumdesk.broker.BrokerType;
import dev.momentumdesk.broker.BrokerSecrets;
import dev.momentumdesk.auth.UserKeys;
import dev.momentumdesk.profile.SettingsService;
import dev.momentumdesk.profile.UserSettings;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * One-off command that creates the first administrator: {@code momentum-desk setup}.
 * Reads "key=base64(value)" lines from stdin (so passwords never appear on a command line) and exits.
 * Keys: displayName, username, email, password, secContact, alpacaKey, alpacaSecret, alpacaPaper,
 * fmpKey, finnhubKey, ibkrAccountId, aiProvider (claude|openai|gemini|grok|qwen|openrouter|huggingface|brave|local|comprehend|none), aiKey, aiModel, aiBaseUrl,
 * awsKeyId, awsRegion (Comprehend: aiKey is the AWS secret access key).
 * Exit codes: 0 ok, 2 invalid input, 3 already set up.
 */
@Singleton
@Requires(env = SetupCommand.ENV)
public class SetupCommand {
    public static final String ENV = "setup";

    private final UserRepository users;
    private final SettingsService settings;
    private final ApiKeyService keys;
    private final BrokerAccountRepository brokers;
    private final BrokerSecrets brokerSecrets;
    private final UserKeys userKeys;
    private final AiSettingsStore ai;

    public SetupCommand(UserRepository users, SettingsService settings, ApiKeyService keys,
                        BrokerAccountRepository brokers, BrokerSecrets brokerSecrets, UserKeys userKeys, AiSettingsStore ai) {
        this.ai = ai;
        this.users = users;
        this.settings = settings;
        this.keys = keys;
        this.brokers = brokers;
        this.brokerSecrets = brokerSecrets;
        this.userKeys = userKeys;
    }

    public static int runCli() {
        try (ApplicationContext ctx = ApplicationContext.builder().deduceEnvironment(false).environments(ENV).start()) {
            var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            return ctx.getBean(SetupCommand.class).execute(read(in), System.out);
        } catch (Exception e) {
            System.out.println("ERROR: " + e.getMessage());
            return 1;
        }
    }

    static Map<String, String> read(BufferedReader in) throws java.io.IOException {
        Map<String, String> values = new HashMap<>();
        for (String line; (line = in.readLine()) != null; ) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String raw = line.substring(eq + 1).trim();
            values.put(line.substring(0, eq).trim(),
                    raw.isEmpty() ? "" : new String(Base64.getDecoder().decode(raw), StandardCharsets.UTF_8).trim());
        }
        return values;
    }

    static List<String> validate(Map<String, String> v) {
        List<String> errors = new ArrayList<>();
        if (v.getOrDefault("displayName", "").isBlank()) errors.add("name is required");
        if (!v.getOrDefault("username", "").toLowerCase().matches(User.USERNAME_PATTERN)) {
            errors.add("login name must be 3-32 characters: a-z, 0-9, . _ - (starting with a letter or digit)");
        }
        if (!v.getOrDefault("email", "").matches(User.EMAIL_PATTERN)) errors.add("email address is invalid");
        if (v.getOrDefault("password", "").length() < UserAdminCommand.MIN_PASSWORD) {
            errors.add("password must have at least " + UserAdminCommand.MIN_PASSWORD + " characters");
        }
        if (v.getOrDefault("alpacaKey", "").isBlank() != v.getOrDefault("alpacaSecret", "").isBlank()) {
            errors.add("Alpaca needs both key ID and secret (or neither)");
        }
        try {
            AiProvider p = AiProvider.parse(v.get("aiProvider"));
            if (p != AiProvider.NONE) {
                errors.addAll(AiSettingsStore.validate(aiUpdate(v), null).stream().map(e -> "AI: " + e).toList());
            }
        } catch (IllegalArgumentException e) {
            errors.add(e.getMessage());
        }
        return errors;
    }

    static AiSettingsStore.ConnectionUpdate aiUpdate(Map<String, String> v) {
        String key = v.getOrDefault("aiKey", "");
        return new AiSettingsStore.ConnectionUpdate(v.getOrDefault("aiProvider", "none"), v.get("aiModel"), key.isBlank() ? null : key,
                v.get("aiBaseUrl"), v.getOrDefault("awsKeyId", "").isBlank() ? null : v.get("awsKeyId").toUpperCase(),
                v.get("awsRegion"), true, null, null);
    }

    public int execute(Map<String, String> v, PrintStream out) {
        long existing = users.count();
        if (existing > 0) {
            out.println("ERROR: already set up (" + existing + " user(s)). Manage users with ./setup.sh users; API keys under Profile.");
            return 3;
        }
        List<String> errors = validate(v);
        if (!errors.isEmpty()) {
            errors.forEach(e -> out.println("ERROR: " + e));
            return 2;
        }
        String email = v.get("email").toLowerCase();
        // the first administrator chose the password in the setup script: no forced change
        User admin = users.save(User.create(v.get("username").toLowerCase(), email, PasswordHasher.hash(v.get("password")),
                v.get("displayName"), "ADMIN", false));
        // the administrator's key for broker credentials, protected by the password just chosen
        admin = users.update(userKeys.unlock(admin, v.get("password")));
        UserSettings s = settings.forUser(admin.id());

        Map<ApiKey, String> apiKeys = new EnumMap<>(ApiKey.class);
        String contact = v.getOrDefault("secContact", "");
        if (!contact.isBlank()) apiKeys.put(ApiKey.SEC_USER_AGENT, "MomentumDesk " + contact);
        apiKeys.put(ApiKey.ALPACA_DATA_KEY, v.get("alpacaKey"));
        apiKeys.put(ApiKey.ALPACA_DATA_SECRET, v.get("alpacaSecret"));
        apiKeys.put(ApiKey.FMP_API_KEY, v.get("fmpKey"));
        apiKeys.put(ApiKey.FINNHUB_API_KEY, v.get("finnhubKey"));
        apiKeys.values().removeIf(x -> x == null || x.isBlank());
        keys.update(apiKeys);

        Long defaultBroker = null;
        String alpacaKey = v.getOrDefault("alpacaKey", "");
        if (!alpacaKey.isBlank()) {
            boolean paper = !"false".equalsIgnoreCase(v.getOrDefault("alpacaPaper", "true"));
            BrokerAccount a = brokers.save(new BrokerAccount(null, admin.id(), BrokerType.ALPACA,
                    paper ? "Alpaca paper" : "Alpaca live", paper, null, null, null, null, null, null));
            a = brokers.update(a.withCredentials(brokerSecrets.seal(a, alpacaKey, "key"),
                    brokerSecrets.seal(a, v.get("alpacaSecret"), "secret"),
                    "…" + alpacaKey.substring(Math.max(0, alpacaKey.length() - 4))));
            defaultBroker = a.id();
            out.println("OK: Alpaca " + (paper ? "paper" : "live") + " account connected (also used for market data)");
        }
        String ibkr = v.getOrDefault("ibkrAccountId", "").toUpperCase();
        if (!ibkr.isBlank()) {
            boolean paper = ibkr.startsWith("D"); // IBKR paper accounts start with DU / DF
            BrokerAccount b = brokers.save(new BrokerAccount(null, admin.id(), BrokerType.IBKR,
                    paper ? "IBKR paper" : "IBKR", paper, null, null, null, ibkr, null, null));
            if (defaultBroker == null) defaultBroker = b.id();
            out.println("OK: IBKR account " + ibkr + " added");
        }
        if (defaultBroker != null) {
            settings.update(new UserSettings(s.userId(), s.minPrice(), s.maxPrice(), s.maxFloatMillions(), s.minRelVolume(),
                    s.minChangePct(), s.minVolume(), s.requireNews(), s.soundAlerts(), s.hotkeysEnabled(),
                    s.liveTradingEnabled(), s.riskPerTrade(), s.rewardRiskRatio(), s.defaultStopCents(), defaultBroker, s.currency()));
        }
        AiProvider p = AiProvider.parse(v.get("aiProvider"));
        if (p != AiProvider.NONE) {
            var a = ai.saveConnection(admin.id(), null, aiUpdate(v));
            out.println("OK: AI news rating with " + p.label + " (" + a.effectiveModel() + "); add more services under Profile");
        }
        out.println("OK: administrator '" + admin.username() + "' created");
        return 0;
    }
}
