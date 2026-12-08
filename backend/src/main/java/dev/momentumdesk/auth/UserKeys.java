package dev.momentumdesk.auth;

import dev.momentumdesk.broker.CredentialCipher;
import dev.momentumdesk.broker.CredentialCipher.NamedKey;
import dev.momentumdesk.common.ApiException;
import io.micronaut.http.HttpStatus;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-user data keys for broker credentials.
 * <p>
 * Each user has a random AES-256 data key. It is stored twice wrapped: first with a key derived from the user's password
 * (PBKDF2-HMAC-SHA256, own salt), then with the server's master key. Unwrapping needs the database, the master key
 * <em>and</em> the password, so stolen data or a stolen host alone does not reveal broker keys.
 * <p>
 * The unwrapped key lives only in memory, from sign-in until sign-out or until the user has had no open window for
 * a few minutes ({@code SessionPresence}). A backend restart forgets all keys: users sign in again to unlock them.
 * A password change re-wraps the key (broker keys stay); an administrator reset cannot, so the keys are deleted.
 */
@Singleton
public class UserKeys {
    private static final Logger log = LoggerFactory.getLogger(UserKeys.class);
    private static final int ITERATIONS = 210_000;
    /** key id inside values sealed with a user's data key: {@code v2.user.<base64>} */
    public static final String USER_KID = "user";
    private static final String PASSWORD_KID = "pw";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CredentialCipher master;
    private final Map<Long, SecretKey> unlocked = new ConcurrentHashMap<>();

    public UserKeys(CredentialCipher master) {
        this.master = master;
    }

    static String aad(Long userId) {
        return "user-dek:" + userId;
    }

    /**
     * After a successful password check: unwraps the user's data key (creating one on first use) and keeps it in
     * memory. Returns the user, with a new wrapped key if one was created; the caller saves it.
     */
    public User unlock(User u, String password) {
        if (u.credKey() == null || u.credSalt() == null) {
            SecretKey dek = newKey();
            unlocked.put(u.id(), dek);
            return wrap(u, dek, password);
        }
        try {
            unlocked.put(u.id(), unwrap(u, password));
            return u;
        } catch (Exception e) {
            // only if the master key changed without CREDENTIALS_KEY_PREVIOUS: broker keys are lost either way
            log.warn("Cannot unwrap the credential key of user {}: {}; creating a new one", u.id(), e.getMessage());
            SecretKey dek = newKey();
            unlocked.put(u.id(), dek);
            return wrap(u, dek, password).withCredentialsNotice(true);
        }
    }

    /** Password change by the user: same data key, wrapped with the new password. */
    public User rewrap(User u, String oldPassword, String newPassword) {
        SecretKey dek = unlocked.get(u.id());
        if (dek == null && u.credKey() != null && u.credSalt() != null) {
            try {
                dek = unwrap(u, oldPassword);
            } catch (Exception e) {
                log.warn("Cannot unwrap the credential key of user {} on password change: {}", u.id(), e.getMessage());
            }
        }
        if (dek == null) dek = newKey();
        unlocked.put(u.id(), dek);
        return wrap(u, dek, newPassword);
    }

    public Optional<SecretKey> key(Long userId) {
        return Optional.ofNullable(unlocked.get(userId));
    }

    public boolean isUnlocked(Long userId) {
        return unlocked.containsKey(userId);
    }

    /** Signed out or no window open any more: the key leaves memory. */
    public void lock(Long userId) {
        if (unlocked.remove(userId) != null) log.debug("Credential key of user {} locked", userId);
    }

    private SecretKey require(Long userId) {
        SecretKey k = unlocked.get(userId);
        if (k == null) {
            throw new ApiException(HttpStatus.LOCKED,
                    "Your broker keys are locked (signed out, window closed for a while or server restarted). Sign in again to unlock them.");
        }
        return k;
    }

    /** Seals a secret with the user's data key; the user must be signed in. */
    public String seal(Long userId, String plain, String aad) {
        if (plain == null || plain.isEmpty()) return null;
        return CredentialCipher.seal(new NamedKey(USER_KID, require(userId)), plain.getBytes(StandardCharsets.UTF_8), aad);
    }

    public String open(Long userId, String enc, String aad) {
        if (enc == null || enc.isEmpty()) return null;
        if (!USER_KID.equals(CredentialCipher.kidOf(enc))) throw new IllegalArgumentException("not sealed with a user key");
        SecretKey k = require(userId);
        try {
            return new String(CredentialCipher.open(k, CredentialCipher.bodyOf(enc), aad), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.CONFLICT, "A stored broker key cannot be decrypted. Enter it again under Profile → Brokers.");
        }
    }

    public static boolean sealedForUser(String enc) {
        return USER_KID.equals(CredentialCipher.kidOf(enc));
    }

    // ---- wrapping ----

    private static SecretKey newKey() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return new SecretKeySpec(raw, "AES");
    }

    private User wrap(User u, SecretKey dek, String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        String inner = CredentialCipher.seal(new NamedKey(PASSWORD_KID, kek(password, salt)), dek.getEncoded(), aad(u.id()));
        String outer = master.encryptBytes(inner.getBytes(StandardCharsets.UTF_8), aad(u.id()));
        return u.withCredentialKey(Base64.getEncoder().encodeToString(salt), outer);
    }

    private SecretKey unwrap(User u, String password) throws Exception {
        String inner = new String(master.decryptBytes(u.credKey(), aad(u.id())), StandardCharsets.UTF_8);
        byte[] salt = Base64.getDecoder().decode(u.credSalt());
        byte[] raw = CredentialCipher.open(kek(password, salt), CredentialCipher.bodyOf(inner), aad(u.id()));
        return new SecretKeySpec(raw, "AES");
    }

    private static SecretKey kek(String password, byte[] salt) {
        char[] pw = password.toCharArray();
        try {
            var spec = new PBEKeySpec(pw, salt, ITERATIONS, 256);
            return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 unavailable", e);
        } finally {
            Arrays.fill(pw, '\0');
        }
    }
}
