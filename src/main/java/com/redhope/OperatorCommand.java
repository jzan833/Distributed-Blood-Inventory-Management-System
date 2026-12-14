package com.redhope;

import com.redhope.service.OperatorAccountService;
import java.io.Console;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Interactive local operator entry point. Server access is the authorization boundary. */
public final class OperatorCommand {
    private OperatorCommand() {}
    public static void run() {
        Console console = System.console();
        if (console == null) throw new IllegalStateException("An interactive console is required");
        console.printf("Operator actions require restricted server access. Never enter passwords or tokens here.%n");
        String action = console.readLine("Action (bootstrap/recover): ");
        if (!"bootstrap".equals(action) && !"recover".equals(action)) throw new IllegalArgumentException("Unknown operator action");
        SpringApplication app = new SpringApplication(RedHopeApplication.class);
        app.setAddCommandLineProperties(false);
        app.addInitializers(context -> context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("operatorSafety",
                Map.of("server.port", "-1", "spring.flyway.enabled", "false", "spring.sql.init.mode", "never",
                       "spring.jpa.hibernate.ddl-auto", "validate"))));
        app.setAdditionalProfiles("v2");
        try (ConfigurableApplicationContext context = app.run()) {
            OperatorAccountService service = context.getBean(OperatorAccountService.class);
            if ("bootstrap".equals(action)) {
                String name = input(console, "Super admin full name: ");
                String email = input(console, "Super admin email: ");
                String phone = input(console, "Super admin phone: ");
                String city = input(console, "Super admin city: ");
                if (!"YES".equals(input(console, "Create the initial super admin and send a setup link? Type YES: "))) return;
                service.bootstrap(name, email, phone, city);
                console.printf("Setup recorded; delivery was attempted after commit. Check the inbox.%n");
            } else {
                console.printf("Verify the account owner by phone or in person. Match their registered email, phone and account ID, and verify the replacement email out of band.%n");
                long id = Long.parseLong(input(console, "Verified account ID: "));
                String registeredEmail = input(console, "Verified registered email: ");
                String phone = input(console, "Verified registered phone: ");
                String replacementEmail = input(console, "Verified replacement email: ");
                String operatorId = input(console, "Operator ID (audit only): ");
                String method = input(console, "Verification method (PHONE/IN_PERSON): ");
                if (!"YES".equals(input(console, "Have all listed checks been completed? Type YES: "))) return;
                service.startRecovery(id, registeredEmail, phone, replacementEmail, operatorId, method);
                console.printf("Recovery recorded; delivery was attempted after commit. The email changes only when the link is confirmed.%n");
            }
        }
    }
    private static String input(Console console, String prompt) {
        String value = console.readLine("%s", prompt);
        if (value == null) throw new IllegalStateException("Console input ended");
        return value.trim();
    }
}
