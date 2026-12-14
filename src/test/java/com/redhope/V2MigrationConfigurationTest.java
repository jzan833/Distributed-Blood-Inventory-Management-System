package com.redhope;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import com.redhope.service.AccountMailProtection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

class V2MigrationConfigurationTest {
    private List<PropertySource<?>> load(String file) throws IOException {
        return new YamlPropertySourceLoader().load(file, new ClassPathResource(file));
    }

    @Test void existingDefaultDoesNotEnableMigrations() throws IOException {
        var base = load("application.yml").get(0);
        assertEquals(false, base.getProperty("spring.flyway.enabled"));
        assertNull(base.getProperty("spring.datasource.url"));
        assertEquals("validate", base.getProperty("spring.jpa.hibernate.ddl-auto"));
        assertEquals("never", base.getProperty("spring.sql.init.mode"));
        assertEquals("sandbox.smtp.mailtrap.io", base.getProperty("spring.mail.host"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "v2,prod", "prod,v2"})
    void renderUsesExistingPasswordsAndVersionedMigrationsWithoutLocalVariables(String profiles) {
        // Load configuration only. No auto-configuration, DB or mail clients.
        try (var context = new GenericApplicationContext()) {
            var env = context.getEnvironment();
            var sources = env.getPropertySources();
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
            sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
            String key = Base64.getEncoder().encodeToString(new byte[32]);
            sources.addFirst(new MapPropertySource("test", Map.of(
                    "spring.config.location","classpath:/application.yml",
                    "spring.profiles.active",profiles, "PORT","10000",
                    "DB_PASSWORD","test-db", "MAIL_PASSWORD","test-mail",
                    "MAIL_FROM","sender@example.test",
                    "REDHOPE_NOTIFICATIONS_ACCOUNT_KEY",key)));
            new ConfigDataApplicationContextInitializer().initialize(context);
            assertTrue(env.getRequiredProperty("spring.datasource.url").endsWith("/defaultdb?sslMode=REQUIRED"));
            assertFalse(env.getRequiredProperty("spring.datasource.username").isBlank());
            assertEquals("test-db", env.getRequiredProperty("spring.datasource.password"));
            assertEquals("test-mail", env.getRequiredProperty("spring.mail.password"));
            assertEquals("live.smtp.mailtrap.io", env.getRequiredProperty("spring.mail.host"));
            assertEquals("2525", env.getRequiredProperty("spring.mail.port"));
            assertEquals("sender@example.test", env.getRequiredProperty("spring.mail.from.address"));
            assertEquals("true", env.getRequiredProperty("spring.mail.properties.mail.smtp.starttls.required"));
            assertEquals("https://redhope.site", env.getRequiredProperty("redhope.public-base-url"));
            assertEquals("true", env.getRequiredProperty("redhope.notifications.worker-enabled"));
            assertEquals(key, env.getRequiredProperty("redhope.notifications.account-key"));
            assertEquals("10000", env.getRequiredProperty("server.port"));
            assertEquals("true", env.getRequiredProperty("server.servlet.session.cookie.secure"));
            assertEquals("true", env.getRequiredProperty("spring.flyway.enabled"));
            assertEquals("false", env.getRequiredProperty("spring.flyway.create-schemas"));
            assertEquals("false", env.getRequiredProperty("spring.flyway.baseline-on-migrate"));
            assertEquals("true", env.getRequiredProperty("spring.flyway.clean-disabled"));
            assertEquals("true", env.getRequiredProperty("spring.flyway.validate-on-migrate"));
            assertEquals("validate", env.getRequiredProperty("spring.jpa.hibernate.ddl-auto"));
            assertEquals("never", env.getRequiredProperty("spring.sql.init.mode"));
        }
    }

    @Test void invalidRenderSecretsBlockMigration() {
        var app = new RedHopeApplication();
        var key = new AccountMailProtection(Base64.getEncoder().encodeToString(new byte[32]));
        assertThrows(IllegalStateException.class, () -> app.productionMigrations(key,"","test-db"));
        assertThrows(IllegalStateException.class, () -> app.productionMigrations(key,"test-mail"," "));
        assertThrows(IllegalStateException.class, () ->
                app.productionMigrations(new AccountMailProtection("invalid"),"test-mail","test-db"));
        assertNotNull(app.productionMigrations(key,"test-mail","test-db"));
    }

    @Test void v2RequiresExplicitTargetAndUsesValidation() throws IOException {
        var documents = load("application-v2.yml");
        var v2 = documents.get(0);
        var local = documents.get(1);
        assertEquals("!prod", local.getProperty("spring.config.activate.on-profile"));
        assertEquals("${V2_DATABASE_URL}", local.getProperty("spring.datasource.url"));
        assertEquals("${V2_DATABASE_USER}", local.getProperty("spring.datasource.username"));
        assertEquals("${V2_DATABASE_PASSWORD}", local.getProperty("spring.datasource.password"));
        assertEquals(true, v2.getProperty("spring.flyway.enabled"));
        assertEquals(false, v2.getProperty("spring.flyway.baseline-on-migrate"));
        assertEquals(true, v2.getProperty("spring.flyway.clean-disabled"));
        assertEquals("never", v2.getProperty("spring.sql.init.mode"));
        assertEquals("validate", v2.getProperty("spring.jpa.hibernate.ddl-auto"));
    }
}
