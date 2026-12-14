package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.redhope.RedHopeApplication;
import com.redhope.enums.Role;
import com.redhope.repository.UserRepository;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Explicit local synthetic workflow only; delivery must be checked in the sandbox inbox. */
@EnabledIfEnvironmentVariable(named="REDHOPE_T04_WORKFLOW_VERIFY", matches="true")
@SpringBootTest(classes=RedHopeApplication.class, properties="redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
class T04SandboxWorkflowIntegrationTest {
    private static final String ALLOWED_URL="jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry registry) {
        if (!ALLOWED_URL.equals(System.getenv("V2_DATABASE_URL")) ||
                !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST")) ||
                !"2525".equals(System.getenv("SPRING_MAIL_PORT")))
            throw new IllegalStateException("Only the authorized local database and Mailtrap Email Testing Sandbox are permitted");
        registry.add("spring.datasource.url", () -> ALLOWED_URL);
        registry.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
        registry.add("spring.mail.host", () -> "sandbox.smtp.mailtrap.io");
        registry.add("spring.mail.port", () -> 2525);
        registry.add("spring.flyway.enabled", () -> false);
        registry.add("spring.sql.init.mode", () -> "never");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("redhope.public-base-url", () -> "http://127.0.0.1:18081");
    }
    @Autowired UserRepository users;
    @Autowired HospitalService hospitals;
    @Autowired OperatorAccountService operator;
    @Autowired AccountMailWorker accountWorker;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @SpyBean JavaMailSender sender;

    @Test void committedSetupResetAndRecoveryFlowsSubmitRealSandboxMessages() throws Exception {
        var actor=users.findById(6L).orElseThrow();
        assertEquals("Synthetic Browser Admin", actor.getFullName());
        assertEquals(Role.ROLE_SUPER_ADMIN, actor.getRole());
        assertTrue(actor.getEmail().startsWith("t04-browser-new-"));
        assertTrue(actor.getEmail().endsWith("@example.test"));
        String suffix=UUID.randomUUID().toString().substring(0, 8);
        String adminEmail="t04-workflow-admin-" + suffix + "@example.test";
        AtomicInteger sent=new AtomicInteger();
        AtomicReference<String> purpose=new AtomicReference<>("setup");
        AtomicReference<MimeMessage> lastMessage=new AtomicReference<>();
        doAnswer(invocation -> {
            try {
                Object result=invocation.callRealMethod(); sent.incrementAndGet();
                lastMessage.set(invocation.getArgument(0));
                System.out.println("Sandbox workflow SMTP accepted: " + purpose.get()); return result;
            } catch (RuntimeException failure) {
                System.err.println("Sandbox workflow SMTP failed: " + purpose.get() + " (" + failure.getClass().getSimpleName() + ")");
                throw failure;
            }
        }).when(sender).send(any(MimeMessage.class));
        hospitals.createHospital("T04 Sandbox Workflow " + suffix,"Synthetic City","Synthetic Address",
                "t04-workflow-hospital@example.test","5550098","Synthetic Admin",adminEmail,null,actor);
        deliverLatest(); assertEquals(1,sent.get(),"Setup mail submission failed");
        var admin=users.findByEmail(adminEmail).orElseThrow();
        assertTrue(text(lastMessage.get()).contains("/account/password#id=" + admin.getId() + "&purpose=setup&token="));
        mvc.perform(post("/account/password").with(csrf()).param("id", admin.getId().toString())
                .param("purpose", "setup").param("token", tokenFrom(lastMessage.get()))
                .param("password", "synthetic-password-1")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login?passwordChanged"));
        Thread.sleep(11000);
        purpose.set("reset");
        mvc.perform(post("/forgot-password").with(csrf()).param("email",adminEmail)).andExpect(status().isOk());
        deliverLatest(); assertEquals(2,sent.get(),"Reset mail submission failed");
        assertTrue(text(lastMessage.get()).contains("/account/password#id=" + admin.getId() + "&purpose=reset&token="));
        mvc.perform(post("/account/password").with(csrf()).param("id",admin.getId().toString())
                .param("purpose","reset").param("token",tokenFrom(lastMessage.get()))
                .param("password","synthetic-password-2")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login?passwordChanged"));
        Thread.sleep(11000);
        purpose.set("recovery");
        operator.startRecovery(actor.getId(),actor.getEmail(),actor.getPhone(),
                "t04-workflow-recovery-" + suffix + "@example.test","synthetic.operator","PHONE");
        deliverLatest(); assertEquals(3,sent.get(),"Recovery mail submission failed");
        assertTrue(text(lastMessage.get()).contains("/account/recovery#id=" + actor.getId() + "&token="));
    }
    private void deliverLatest() { accountWorker.deliver(jdbc.queryForObject("SELECT MAX(id) FROM account_mail_outbox",Long.class)); }
    private static String text(MimeMessage message) throws Exception {
        message.saveChanges();
        return T09LocalDatabaseIntegrationTest.plainText(message);
    }
    private static String tokenFrom(MimeMessage message) throws Exception {
        var match=java.util.regex.Pattern.compile("token=([A-Za-z0-9_-]{43})").matcher(text(message));
        assertTrue(match.find(), "Synthetic link is missing its token");
        return match.group(1);
    }
}
