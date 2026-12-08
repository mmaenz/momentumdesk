package dev.momentumdesk.broker;

import dev.momentumdesk.auth.UserKeys;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Broker API keys, sealed with the owner's data key ({@link UserKeys}) and bound to their row
 * ({@code broker:<user>:<account>:key|secret}). They can be read only while the owner is signed in.
 */
@Singleton
public class BrokerSecrets {
    private static final Logger log = LoggerFactory.getLogger(BrokerSecrets.class);
    public static final String KEY = "key";
    public static final String SECRET = "secret";

    private final BrokerAccountRepository accounts;
    private final UserKeys keys;
    private final CredentialCipher master;

    public BrokerSecrets(BrokerAccountRepository accounts, UserKeys keys, CredentialCipher master) {
        this.accounts = accounts;
        this.keys = keys;
        this.master = master;
    }

    public static String aad(BrokerAccount a, String field) {
        if (a.id() == null) throw new IllegalStateException("broker account must be saved before its keys are sealed");
        return "broker:" + a.userId() + ":" + a.id() + ":" + field;
    }

    public String apiKey(BrokerAccount a) {
        return open(a, a.apiKeyEnc(), KEY);
    }

    public String apiSecret(BrokerAccount a) {
        return open(a, a.apiSecretEnc(), SECRET);
    }

    private String open(BrokerAccount a, String enc, String field) {
        if (enc == null) return null;
        // values from before per-user keys are re-sealed at sign-in; until then the master key still opens them
        return UserKeys.sealedForUser(enc) ? keys.open(a.userId(), enc, aad(a, field)) : master.decrypt(enc, aad(a, field));
    }

    public String seal(BrokerAccount a, String plain, String field) {
        return keys.seal(a.userId(), plain, aad(a, field));
    }

    /**
     * Right after sign-in: re-seals keys still stored with the master key (older versions) with the user's key, and
     * deletes keys that can no longer be opened. Returns true if any were deleted.
     */
    public boolean afterUnlock(Long userId) {
        boolean deleted = false;
        for (BrokerAccount a : accounts.findByUserIdOrderByIdAsc(userId)) {
            if (a.apiKeyEnc() == null && a.apiSecretEnc() == null) continue;
            try {
                String k = apiKey(a);
                String s = apiSecret(a);
                if (UserKeys.sealedForUser(a.apiKeyEnc()) && (a.apiSecretEnc() == null || UserKeys.sealedForUser(a.apiSecretEnc()))) continue;
                accounts.update(a.withCredentials(seal(a, k, KEY), seal(a, s, SECRET), a.apiKeyHint()));
                log.info("Broker account {} of user {}: keys re-sealed with the user's key", a.id(), userId);
            } catch (RuntimeException e) {
                log.warn("Broker account {} of user {}: stored keys cannot be opened ({}); deleting them", a.id(), userId, e.getMessage());
                accounts.update(a.withCredentials(null, null, null));
                deleted = true;
            }
        }
        return deleted;
    }

    /** Administrator password reset: the user's key is gone, so are their broker keys. Returns how many accounts had keys. */
    public int deleteAll(Long userId) {
        int n = 0;
        for (BrokerAccount a : accounts.findByUserIdOrderByIdAsc(userId)) {
            if (a.apiKeyEnc() == null && a.apiSecretEnc() == null) continue;
            accounts.update(a.withCredentials(null, null, null));
            n++;
        }
        return n;
    }
}
