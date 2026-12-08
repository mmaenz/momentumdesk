package dev.momentumdesk.system;

import dev.momentumdesk.auth.PasswordHasher;
import dev.momentumdesk.auth.User;
import dev.momentumdesk.auth.UserRepository;
import dev.momentumdesk.broker.BrokerSecrets;
import dev.momentumdesk.profile.SettingsService;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * User management from the command line only ({@code momentum-desk users}, driven by {@code ./setup.sh users}); the web
 * app has no way to create, change or delete accounts. Reads "key=base64(value)" lines from stdin like setup.
 * <ul>
 *   <li>action=list → one line per user: {@code USER<TAB>username<TAB>email<TAB>role<TAB>name<TAB>mustChange<TAB>created}</li>
 *   <li>action=add: username, email, displayName, role (USER|ADMIN), password → must change it at first login</li>
 *   <li>action=edit: username, optional email, optional password (a reset: all sessions end, change required)</li>
 *   <li>action=delete: username (with all of the user's data; the last administrator cannot be deleted)</li>
 * </ul>
 * Exit codes: 0 ok, 2 invalid input, 4 not found, 5 not allowed.
 */
@Singleton
@Requires(env = SetupCommand.ENV)
public class UserAdminCommand {
    public static final int MIN_PASSWORD = 12;

    private final UserRepository users;
    private final SettingsService settings;
    private final BrokerSecrets brokerSecrets;

    public UserAdminCommand(UserRepository users, SettingsService settings, BrokerSecrets brokerSecrets) {
        this.users = users;
        this.settings = settings;
        this.brokerSecrets = brokerSecrets;
    }

    public static int runCli() {
        try (ApplicationContext ctx = ApplicationContext.builder().deduceEnvironment(false).environments(SetupCommand.ENV).start()) {
            var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            return ctx.getBean(UserAdminCommand.class).execute(SetupCommand.read(in), System.out);
        } catch (Exception e) {
            System.out.println("ERROR: " + e.getMessage());
            return 1;
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\t\\r\\n]", " ").strip();
    }

    public int execute(Map<String, String> v, PrintStream out) {
        String action = v.getOrDefault("action", "");
        return switch (action) {
            case "list" -> list(out);
            case "add" -> add(v, out);
            case "edit" -> edit(v, out);
            case "delete" -> delete(v, out);
            default -> {
                out.println("ERROR: unknown action '" + action + "' (list, add, edit, delete)");
                yield 2;
            }
        };
    }

    private int list(PrintStream out) {
        for (User u : users.findAllOrderByUsername()) {
            out.println(String.join("\t", "USER", u.username(), u.email(), u.role(), clean(u.displayName()),
                    u.mustChangePassword() ? "yes" : "no", u.createdAt() == null ? "" : u.createdAt().toString().substring(0, 10)));
        }
        return 0;
    }

    static List<String> validateNew(Map<String, String> v) {
        List<String> errors = new ArrayList<>();
        if (!v.getOrDefault("username", "").toLowerCase().matches(User.USERNAME_PATTERN)) {
            errors.add("login name must be 3-32 characters: a-z, 0-9, . _ - (starting with a letter or digit)");
        }
        if (!v.getOrDefault("email", "").matches(User.EMAIL_PATTERN)) errors.add("email address is invalid");
        if (v.getOrDefault("displayName", "").isBlank() || v.get("displayName").length() > 100) errors.add("name is required (max. 100 characters)");
        if (!List.of("USER", "ADMIN").contains(v.getOrDefault("role", "USER"))) errors.add("role must be USER or ADMIN");
        if (v.getOrDefault("password", "").length() < MIN_PASSWORD) errors.add("password must have at least " + MIN_PASSWORD + " characters");
        return errors;
    }

    private int add(Map<String, String> v, PrintStream out) {
        List<String> errors = validateNew(v);
        String username = v.getOrDefault("username", "").toLowerCase();
        String email = v.getOrDefault("email", "").toLowerCase();
        if (errors.isEmpty() && users.existsByUsername(username)) errors.add("login name '" + username + "' is already taken");
        if (errors.isEmpty() && users.existsByEmail(email)) errors.add("email " + email + " is already used by another account");
        if (!errors.isEmpty()) {
            errors.forEach(e -> out.println("ERROR: " + e));
            return 2;
        }
        User u = users.save(User.create(username, email, PasswordHasher.hash(v.get("password")), v.get("displayName").strip(),
                v.getOrDefault("role", "USER"), true));
        settings.forUser(u.id());
        out.println("OK: " + u.role().toLowerCase() + " '" + u.username() + "' added; the password must be changed at the first login");
        return 0;
    }

    private Optional<User> find(Map<String, String> v) {
        return users.findByUsername(v.getOrDefault("username", "").toLowerCase());
    }

    private int edit(Map<String, String> v, PrintStream out) {
        Optional<User> found = find(v);
        if (found.isEmpty()) {
            out.println("ERROR: no user '" + v.getOrDefault("username", "") + "'");
            return 4;
        }
        User u = found.get();
        String email = v.getOrDefault("email", "").toLowerCase();
        String password = v.getOrDefault("password", "");
        if (email.isEmpty() && password.isEmpty()) {
            out.println("ERROR: nothing to change");
            return 2;
        }
        if (!email.isEmpty()) {
            if (!email.matches(User.EMAIL_PATTERN)) {
                out.println("ERROR: email address is invalid");
                return 2;
            }
            Optional<User> other = users.findByEmail(email);
            if (other.isPresent() && !other.get().id().equals(u.id())) {
                out.println("ERROR: email " + email + " is already used by another account");
                return 2;
            }
            u = u.withEmail(email);
        }
        if (!password.isEmpty()) {
            if (password.length() < MIN_PASSWORD) {
                out.println("ERROR: password must have at least " + MIN_PASSWORD + " characters");
                return 2;
            }
        }
        int deletedKeys = 0;
        if (!password.isEmpty()) {
            // the broker keys are encrypted with a key only the old password can unlock: they cannot be kept
            deletedKeys = brokerSecrets.deleteAll(u.id());
            u = u.withPasswordReset(PasswordHasher.hash(password), deletedKeys > 0);
        }
        users.update(u);
        if (!email.isEmpty()) out.println("OK: email of '" + u.username() + "' is now " + email);
        if (!password.isEmpty()) out.println("OK: password of '" + u.username() + "' reset; signed out everywhere, must change it at the next login");
        if (deletedKeys > 0) {
            out.println("WARNING: the stored broker API keys of '" + u.username() + "' (" + deletedKeys + " connection(s)) were deleted: "
                    + "they are encrypted with the user's password. The user is told at the next login to enter them again "
                    + "under Profile → Brokers.");
        }
        return 0;
    }

    private int delete(Map<String, String> v, PrintStream out) {
        Optional<User> found = find(v);
        if (found.isEmpty()) {
            out.println("ERROR: no user '" + v.getOrDefault("username", "") + "'");
            return 4;
        }
        User u = found.get();
        if ("ADMIN".equals(u.role()) && users.countByRole("ADMIN") <= 1) {
            out.println("ERROR: '" + u.username() + "' is the last administrator and cannot be deleted");
            return 5;
        }
        users.delete(u); // journal, brokers, alerts, watchlist, AI settings and ratings are removed with it (ON DELETE CASCADE)
        out.println("OK: user '" + u.username() + "' and all of their data deleted");
        return 0;
    }
}
