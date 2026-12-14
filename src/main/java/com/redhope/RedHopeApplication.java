package com.redhope;

import java.util.concurrent.Executor;

import com.redhope.service.AccountMailProtection;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@SpringBootApplication
@EnableAsync
@org.springframework.scheduling.annotation.EnableScheduling
public class RedHopeApplication {

    public static void main(String[] args) {
        if (args.length > 0 && "--operator".equals(args[0])) {
            if (args.length != 1) throw new IllegalArgumentException("Operator mode does not accept command-line options");
            OperatorCommand.run();
            return;
        }
        SpringApplication.run(RedHopeApplication.class, args);
    }

    // Fail before changing the schema if Render cannot deliver protected setup links.
    @Bean
    @Profile("prod")
    FlywayMigrationStrategy productionMigrations(AccountMailProtection protection,
            @Value("${spring.mail.password}") String mailPassword,
            @Value("${spring.datasource.password}") String dbPassword) {
        if (mailPassword.isBlank() || dbPassword.isBlank()) {
            throw new IllegalStateException("Configure both Render passwords before migration.");
        }
        protection.validateKey();
        return flyway -> flyway.migrate();
    }

    @Bean(name = "emailTaskExecutor")
    public Executor emailTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(5);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("email-async-");
        executor.setAwaitTerminationSeconds(60);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.initialize();
        return executor;
    }
}
