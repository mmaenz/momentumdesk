package dev.momentumdesk.system;

import java.util.List;
import java.util.Map;

/** Test access to package-private validation. */
public final class UserAdminCommandAccess {
    private UserAdminCommandAccess() {}

    public static List<String> validateNew(Map<String, String> v) {
        return UserAdminCommand.validateNew(v);
    }
}
