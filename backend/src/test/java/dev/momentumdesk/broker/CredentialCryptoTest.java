package dev.momentumdesk.broker;

import dev.momentumdesk.auth.User;
import dev.momentumdesk.auth.UserKeys;
import dev.momentumdesk.common.ApiException;
import io.micronaut.http.HttpStatus;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class CredentialCryptoTest {
    static String key(int seed) {
        byte[] k = new byte[32];
        k[0] = (byte) seed;
        return Base64.getEncoder().encodeToString(k);
    }

    /** The format before key ids and associated data. */
    static String legacy(String b64Key, String plain) throws Exception {
        byte[] iv = new byte[12];
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Base64.getDecoder().decode(b64Key), "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + ct.length).put(iv).put(ct).array());
    }

    @Test
    void sealedValuesCarryKeyIdAndAreBoundToTheirRow() {
        CredentialCipher c = new CredentialCipher(key(1));
        String enc = c.encrypt("s3cret", "broker:1:5:key");
        assertTrue(enc.startsWith("v2." + c.currentKid() + "."));
        assertTrue(c.isCurrent(enc));
        assertEquals("s3cret", c.decrypt(enc, "broker:1:5:key"));
        // copied to another user's row: does not decrypt
        assertThrows(BrokerException.class, () -> c.decrypt(enc, "broker:2:5:key"));
    }

    @Test
    void readsLegacyValues() throws Exception {
        CredentialCipher c = new CredentialCipher(key(1));
        String old = legacy(key(1), "old-secret");
        assertEquals("old-secret", c.decrypt(old, "ignored for the old format"));
        assertFalse(c.isCurrent(old));
    }

    @Test
    void previousKeyKeepsValuesReadableForRotation() throws Exception {
        String sealedWithOld = new CredentialCipher(key(1)).encrypt("v", "system:X");
        CredentialCipher rotated = new CredentialCipher(null, key(2), null, key(1));
        assertEquals("v", rotated.decrypt(sealedWithOld, "system:X"));
        assertFalse(rotated.isCurrent(sealedWithOld));
        assertEquals("v", rotated.decrypt(legacy(key(1), "v"), null));
        String resealed = rotated.encrypt("v", "system:X");
        assertTrue(rotated.isCurrent(resealed));
        // without the previous key: a clear error instead of garbage
        BrokerException e = assertThrows(BrokerException.class, () -> new CredentialCipher(key(2)).decrypt(sealedWithOld, "system:X"));
        assertTrue(e.getMessage().contains("CREDENTIALS_KEY_PREVIOUS"));
    }

    static User user() {
        return User.create("ann", "ann@example.com", "h", "Ann", "USER", false).withProfile("Ann", "UTC");
    }

    static User withId(User u, long id) {
        return new User(id, u.username(), u.email(), u.passwordHash(), u.displayName(), u.role(), u.timezone(),
                u.mustChangePassword(), u.tokenVersion(), null, u.credSalt(), u.credKey(), u.credentialsNotice());
    }

    @Test
    void userKeyNeedsPasswordAndSurvivesPasswordChange() {
        CredentialCipher master = new CredentialCipher(key(1));
        UserKeys keys = new UserKeys(master);
        User u = keys.unlock(withId(user(), 7), "first-password-123");
        assertNotNull(u.credKey());
        String sealed = keys.seal(7L, "alpaca-secret", "broker:7:1:secret");
        assertTrue(UserKeys.sealedForUser(sealed));

        // signed out: locked
        keys.lock(7L);
        ApiException locked = assertThrows(ApiException.class, () -> keys.open(7L, sealed, "broker:7:1:secret"));
        assertEquals(HttpStatus.LOCKED, locked.status());

        // sign in again with the password: same key
        keys.unlock(u, "first-password-123");
        assertEquals("alpaca-secret", keys.open(7L, sealed, "broker:7:1:secret"));

        // password change re-wraps: keys stay usable with the new password only
        User changed = keys.rewrap(u, "first-password-123", "second-password-456");
        keys.lock(7L);
        keys.unlock(changed, "second-password-456");
        assertEquals("alpaca-secret", keys.open(7L, sealed, "broker:7:1:secret"));

        // the old wrapped key cannot be opened with a wrong password: a new key, and the notice is set
        keys.lock(7L);
        User wrong = keys.unlock(changed, "not-the-password");
        assertTrue(wrong.credentialsNotice());
        assertThrows(ApiException.class, () -> keys.open(7L, sealed, "broker:7:1:secret"));
    }

    @Test
    void wrappedKeyNeedsTheMasterKeyToo() {
        UserKeys keys = new UserKeys(new CredentialCipher(key(1)));
        User u = keys.unlock(withId(user(), 3), "password-abcdef");
        keys.lock(3L);
        // same database row, other server key: cannot be unwrapped even with the right password
        User other = new UserKeys(new CredentialCipher(key(9))).unlock(u, "password-abcdef");
        assertTrue(other.credentialsNotice());
    }
}
