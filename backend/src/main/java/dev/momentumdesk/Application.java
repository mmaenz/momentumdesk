package dev.momentumdesk;

import dev.momentumdesk.system.SetupCommand;
import dev.momentumdesk.system.UserAdminCommand;
import io.micronaut.runtime.Micronaut;

public class Application {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("setup")) {
            System.exit(SetupCommand.runCli());
        }
        if (args.length > 0 && args[0].equals("users")) {
            System.exit(UserAdminCommand.runCli());
        }
        Micronaut.run(Application.class, args);
    }
}
