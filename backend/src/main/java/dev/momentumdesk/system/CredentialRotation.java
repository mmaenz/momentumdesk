package dev.momentumdesk.system;

import dev.momentumdesk.ai.AiConnection;
import dev.momentumdesk.ai.AiConnectionRepository;
import dev.momentumdesk.ai.AiSettingsStore;
import dev.momentumdesk.auth.User;
import dev.momentumdesk.auth.UserKeys;
import dev.momentumdesk.auth.UserRepository;
import dev.momentumdesk.broker.BrokerAccount;
import dev.momentumdesk.broker.BrokerAccountRepository;
import dev.momentumdesk.broker.BrokerSecrets;
import dev.momentumdesk.broker.CredentialCipher;
import dev.momentumdesk.notify.DiscordSettings;
import dev.momentumdesk.notify.DiscordStore;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.UnaryOperator;

/**
 * At startup: re-seals every secret that is still in the old format (no key id, no associated data) or sealed with
 * CREDENTIALS_KEY_PREVIOUS, with the current master key. After a rotation has run once, CREDENTIALS_KEY_PREVIOUS can
 * be removed. Broker keys sealed with a user's own key are not touched (they do not use the master key); older broker
 * keys still under the master key are re-sealed here and moved to the user's key at their next sign-in.
 */
@Requires(notEnv = SetupCommand.ENV)
@Singleton
public class CredentialRotation {
    private static final Logger log = LoggerFactory.getLogger(CredentialRotation.class);

    private final CredentialCipher cipher;
    private final SystemSettingRepository settings;
    private final AiConnectionRepository ai;
    private final UserRepository users;
    private final BrokerAccountRepository brokers;
    private final DiscordStore discord;

    public CredentialRotation(CredentialCipher cipher, SystemSettingRepository settings, AiConnectionRepository ai,
                              UserRepository users, BrokerAccountRepository brokers, DiscordStore discord) {
        this.cipher = cipher;
        this.settings = settings;
        this.ai = ai;
        this.users = users;
        this.brokers = brokers;
        this.discord = discord;
    }

    @EventListener
    void onStartup(StartupEvent e) {
        int n = 0;
        try {
            n = run();
        } catch (RuntimeException ex) {
            log.error("Re-encrypting stored secrets failed: {}", ex.getMessage());
        }
        if (n > 0) log.info("Re-encrypted {} stored secret(s) with the current key ({})", n, cipher.currentKid());
    }

    int run() {
        int n = 0;
        for (SystemSetting s : settings.findAll()) {
            if (!s.secret() || cipher.isCurrent(s.value())) continue;
            ApiKey k;
            try {
                k = ApiKey.valueOf(s.name());
            } catch (IllegalArgumentException ex) {
                continue;
            }
            String aad = ApiKeyService.aad(k);
            settings.update(new SystemSetting(s.name(), cipher.encrypt(cipher.decrypt(s.value(), aad), aad), true, null));
            n++;
        }
        for (AiConnection c : ai.findAll()) {
            String api = reseal(c.apiKeyEnc(), AiSettingsStore.aad(c.userId(), c.provider(), "api"));
            String admin = reseal(c.adminKeyEnc(), AiSettingsStore.aad(c.userId(), c.provider(), "admin"));
            if (api == null && admin == null) continue;
            ai.update(c.withKeys(api != null ? api : c.apiKeyEnc(), admin != null ? admin : c.adminKeyEnc()));
            n++;
        }
        for (User u : users.findAll()) {
            if (u.credKey() == null || cipher.isCurrent(u.credKey())) continue;
            String aad = "user-dek:" + u.id();
            users.update(u.withCredentialKey(u.credSalt(), cipher.encryptBytes(cipher.decryptBytes(u.credKey(), aad), aad)));
            n++;
        }
        for (BrokerAccount a : brokers.findAll()) {
            UnaryOperator<String> key = v -> UserKeys.sealedForUser(v) ? null : reseal(v, BrokerSecrets.aad(a, BrokerSecrets.KEY));
            UnaryOperator<String> secret = v -> UserKeys.sealedForUser(v) ? null : reseal(v, BrokerSecrets.aad(a, BrokerSecrets.SECRET));
            String k = key.apply(a.apiKeyEnc());
            String s = secret.apply(a.apiSecretEnc());
            if (k == null && s == null) continue;
            brokers.update(a.withCredentials(k != null ? k : a.apiKeyEnc(), s != null ? s : a.apiSecretEnc(), a.apiKeyHint()));
            n++;
        }
        String webhook = reseal(discord.get().webhookEnc(), DiscordSettings.AAD);
        if (webhook != null) {
            discord.updateWebhook(webhook);
            n++;
        }
        return n;
    }

    /** The value re-sealed with the current key, or null if it is already current (or empty). */
    private String reseal(String enc, String aad) {
        if (enc == null || enc.isEmpty() || cipher.isCurrent(enc)) return null;
        return cipher.encrypt(cipher.decrypt(enc, aad), aad);
    }
}
