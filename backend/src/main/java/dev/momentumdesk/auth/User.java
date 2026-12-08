package dev.momentumdesk.auth;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.DateCreated;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;

/**
 * username (login name) and email are stored lower-case. role: ADMIN or USER.
 * mustChangePassword: set for users added or reset from the command line; the app is locked until it is changed.
 * tokenVersion: part of every sign-in token; raising it ends all sessions of the user.
 * credSalt / credKey: the user's wrapped data key for broker credentials (see {@link UserKeys}).
 * credentialsNotice: stored broker keys were deleted by a password reset; the UI asks the user to enter them again.
 */
@MappedEntity("users")
public record User(
        @Id @GeneratedValue @Nullable Long id,
        String username,
        String email,
        String passwordHash,
        String displayName,
        String role,
        String timezone,
        boolean mustChangePassword,
        int tokenVersion,
        @DateCreated @Nullable Instant createdAt,
        @Nullable String credSalt,
        @Nullable String credKey,
        boolean credentialsNotice) {

    public static final String USERNAME_PATTERN = "[a-z0-9][a-z0-9._-]{2,31}";
    public static final String EMAIL_PATTERN = "[^@\\s]+@[^@\\s]+\\.[^@\\s]+";

    public static User create(String username, String email, String passwordHash, String displayName, String role,
                              boolean mustChangePassword) {
        return new User(null, username, email, passwordHash, displayName, role, "America/New_York", mustChangePassword, 0, null, null, null, false);
    }

    public User withProfile(String displayName, String timezone) {
        return new User(id, username, email, passwordHash, displayName, role, timezone, mustChangePassword, tokenVersion, createdAt, credSalt, credKey, credentialsNotice);
    }

    /** The user chose a new password: other sessions end, the forced change is done. */
    public User withPasswordHash(String hash) {
        return new User(id, username, email, hash, displayName, role, timezone, false, tokenVersion + 1, createdAt, credSalt, credKey, credentialsNotice);
    }

    /**
     * An administrator reset the password: all sessions end and the user must choose a new one at the next login. The
     * data key was protected by the old password and is gone; {@code credentialsLost} = stored broker keys were deleted.
     */
    public User withPasswordReset(String hash, boolean credentialsLost) {
        return new User(id, username, email, hash, displayName, role, timezone, true, tokenVersion + 1, createdAt,
                null, null, credentialsNotice || credentialsLost);
    }

    public User withCredentialKey(String salt, String wrappedKey) {
        return new User(id, username, email, passwordHash, displayName, role, timezone, mustChangePassword, tokenVersion,
                createdAt, salt, wrappedKey, credentialsNotice);
    }

    public User withCredentialsNotice(boolean notice) {
        return new User(id, username, email, passwordHash, displayName, role, timezone, mustChangePassword, tokenVersion,
                createdAt, credSalt, credKey, notice);
    }

    public User withEmail(String email) {
        return new User(id, username, email, passwordHash, displayName, role, timezone, mustChangePassword, tokenVersion, createdAt, credSalt, credKey, credentialsNotice);
    }
}
