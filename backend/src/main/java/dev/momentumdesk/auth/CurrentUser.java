package dev.momentumdesk.auth;

import io.micronaut.security.authentication.Authentication;

/** The JWT subject is the numeric user id. */
public final class CurrentUser {
    private CurrentUser() {}

    public static Long id(Authentication auth) {
        return Long.valueOf(auth.getName());
    }
}
