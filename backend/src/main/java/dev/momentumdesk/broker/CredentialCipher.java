package dev.momentumdesk.broker;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * AES-256-GCM for secrets at rest, with the server's master key ({@code CREDENTIALS_KEY}).
 * <p>
 * Stored format: {@code v2.<kid>.<base64(iv | ciphertext+tag)>}. {@code kid} names the key (first 8 hex digits of
 * its SHA-256), so the key can be rotated: values sealed with {@code CREDENTIALS_KEY_PREVIOUS} stay readable and are
 * re-sealed with the current key at startup ({@link CredentialRotation}). Every value is bound to where it is stored by
 * GCM associated data (e.g. {@code broker:<user>:<account>:key}): a ciphertext copied into another row or to another
 * user does not decrypt. Values without the {@code v2.} prefix are the old format (no key id, no associated data).
 * <p>
 * The keys are read from a file (Docker secret, {@code CREDENTIALS_KEY_FILE}) or, for old installs, the environment.
 */
@Singleton
public class CredentialCipher {
    private static final Logger log = LoggerFactory.getLogger(CredentialCipher.class);
    static final String PREFIX = "v2.";
    private static final int IV_LEN = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    public record NamedKey(String kid, SecretKey key) {}

    private final NamedKey current;
    private final NamedKey previous;

    @Inject
    public CredentialCipher(@Value("${app.crypto.key-file:}") String keyFile, @Value("${app.crypto.key:}") String key,
                            @Value("${app.crypto.previous-key-file:}") String previousFile,
                            @Value("${app.crypto.previous-key:}") String previousKey) {
        String fromFile = readFile(keyFile);
        if (fromFile != null && key != null && !key.isBlank()) {
            log.warn("CREDENTIALS_KEY is set in the environment and as a secret file; using the file. "
                    + "Remove CREDENTIALS_KEY from .env (run ./setup.sh again to move it).");
        }
        String k = fromFile != null ? fromFile : key;
        if (k == null || k.isBlank()) {
            throw new IllegalStateException("No credentials key: set CREDENTIALS_KEY_FILE (Docker secret) or CREDENTIALS_KEY. "
                    + "Generate one with: openssl rand -base64 32");
        }
        this.current = named(k, "CREDENTIALS_KEY");
        String prev = readFile(previousFile);
        if (prev == null && previousKey != null && !previousKey.isBlank()) prev = previousKey;
        this.previous = prev == null ? null : named(prev, "CREDENTIALS_KEY_PREVIOUS");
    }

    /** Tests and tools: a single key. */
    public CredentialCipher(String base64Key) {
        this(null, base64Key, null, null);
    }

    private static String readFile(String file) {
        if (file == null || file.isBlank()) return null;
        try {
            String s = Files.readString(Path.of(file)).strip();
            return s.isEmpty() ? null : s;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read the credentials key file " + file + ": " + e.getMessage());
        }
    }

    private static NamedKey named(String base64, String name) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + " is not valid base64");
        }
        if (raw.length != 32) throw new IllegalStateException(name + " must decode to 32 bytes, got " + raw.length);
        return new NamedKey(kid(raw), new SecretKeySpec(raw, "AES"));
    }

    static String kid(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw), 0, 4);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public String currentKid() {
        return current.kid();
    }

    /** Seals with the master key, bound to {@code aad}. null/empty stays null. */
    public String encrypt(String plain, String aad) {
        if (plain == null || plain.isEmpty()) return null;
        return seal(current, plain.getBytes(StandardCharsets.UTF_8), aad);
    }

    public String decrypt(String enc, String aad) {
        if (enc == null || enc.isEmpty()) return null;
        return new String(openBytes(enc, aad), StandardCharsets.UTF_8);
    }

    /** Raw bytes variant (wrapped user keys). */
    public String encryptBytes(byte[] plain, String aad) {
        return seal(current, plain, aad);
    }

    public byte[] decryptBytes(String enc, String aad) {
        return openBytes(enc, aad);
    }

    /** True if {@code enc} is sealed with the current master key in the current format. */
    public boolean isCurrent(String enc) {
        return enc != null && enc.startsWith(PREFIX + current.kid() + ".");
    }

    private byte[] openBytes(String enc, String aad) {
        try {
            if (!enc.startsWith(PREFIX)) return legacy(enc);
            String[] p = enc.split("\\.", 3);
            if (p.length != 3) throw new IllegalArgumentException("bad format");
            NamedKey k = p[1].equals(current.kid()) ? current
                    : previous != null && p[1].equals(previous.kid()) ? previous : null;
            if (k == null) {
                throw new BrokerException("A stored secret was encrypted with an unknown key (" + p[1]
                        + "). Set CREDENTIALS_KEY_PREVIOUS to the old key so it can be re-encrypted.");
            }
            return open(k.key(), p[2], aad);
        } catch (BrokerException e) {
            throw e;
        } catch (Exception e) {
            throw new BrokerException("Stored credentials cannot be decrypted (was CREDENTIALS_KEY changed?)");
        }
    }

    /** Old format: base64(iv | ct) with no associated data. */
    private byte[] legacy(String enc) throws Exception {
        try {
            return open(current.key(), enc, null);
        } catch (Exception e) {
            if (previous == null) throw e;
            return open(previous.key(), enc, null);
        }
    }

    // ---- primitives, also used for per-user keys ----

    public static String seal(NamedKey k, byte[] plain, String aad) {
        try {
            byte[] iv = new byte[IV_LEN];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, k.key(), new GCMParameterSpec(128, iv));
            if (aad != null) c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] ct = c.doFinal(plain);
            String body = Base64.getEncoder().encodeToString(ByteBuffer.allocate(IV_LEN + ct.length).put(iv).put(ct).array());
            return PREFIX + k.kid() + "." + body;
        } catch (Exception e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    /** Opens the base64 body of a sealed value (without the {@code v2.<kid>.} prefix). */
    public static byte[] open(SecretKey key, String body, String aad) throws Exception {
        byte[] all = Base64.getDecoder().decode(body);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, IV_LEN));
        if (aad != null) c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        return c.doFinal(all, IV_LEN, all.length - IV_LEN);
    }

    /** The key id inside a sealed value, or null for the old format. */
    public static String kidOf(String enc) {
        if (enc == null || !enc.startsWith(PREFIX)) return null;
        String[] p = enc.split("\\.", 3);
        return p.length == 3 ? p[1] : null;
    }

    public static String bodyOf(String enc) {
        return enc.split("\\.", 3)[2];
    }
}
