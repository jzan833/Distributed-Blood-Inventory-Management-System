package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.LocalDateTime;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** Handler-only synthetic SMTP check; actual durable workflows are exercised by the T09 local suite. */
@EnabledIfEnvironmentVariable(named="REDHOPE_SANDBOX_VERIFY",matches="true")
class MailtrapSandboxDeliveryTest {
    private JavaMailSenderImpl sandbox() {
        assertEquals("sandbox.smtp.mailtrap.io",System.getenv("SPRING_MAIL_HOST"));assertEquals("2525",System.getenv("SPRING_MAIL_PORT"));
        var smtp=new JavaMailSenderImpl();smtp.setHost("sandbox.smtp.mailtrap.io");smtp.setPort(2525);
        smtp.setUsername(System.getenv("SPRING_MAIL_USERNAME"));smtp.setPassword(System.getenv("SPRING_MAIL_PASSWORD"));
        Properties props=smtp.getJavaMailProperties();props.setProperty("mail.smtp.auth","true");props.setProperty("mail.smtp.starttls.enable","true");
        props.setProperty("mail.smtp.starttls.required","true");props.setProperty("mail.smtp.connectiontimeout","5000");
        props.setProperty("mail.smtp.timeout","5000");props.setProperty("mail.smtp.writetimeout","5000");
        return smtp;
    }

    @Test
    @EnabledIfEnvironmentVariable(named="REDHOPE_REMINDER_VERIFY",matches="true")
    void syntheticReminder() {
        submit(NotificationOutboxService.Kind.REMINDER,"REMINDER","my");
    }

    @Test
    @EnabledIfEnvironmentVariable(named="REDHOPE_WORKFLOW_SAMPLE",matches="true")
    void syntheticWorkflowSamples() throws InterruptedException {
        submit(NotificationOutboxService.Kind.REQUEST,"APPROVED","en");
        Thread.sleep(11000);
        submit(NotificationOutboxService.Kind.DONATION,"APPROVED","my");
        Thread.sleep(11000);
        submit(NotificationOutboxService.Kind.URGENT,"PUBLISHED","en");
    }

    private void submit(NotificationOutboxService.Kind kind,String status,String language) {
        var resolver=new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        var engine=new TemplateEngine();
        engine.setTemplateResolver(resolver);
        var renderer=new NotificationEmailRenderer(new EmailTemplateService(engine),"http://127.0.0.1:18081");
        var delivery=mock(NotificationDeliveryService.class);
        var item=new NotificationOutboxService.Item(1,kind,
                1,status,null,language,LocalDateTime.now(),null,"SENDING");
        var claim=new NotificationDeliveryService.Claim(item,"synthetic@example.test","synthetic");
        when(delivery.claim(1)).thenReturn(claim);
        new NotificationWorker(mock(JdbcTemplate.class),delivery,renderer,sandbox(),
                "synthetic@example.test","Redhope",false).deliver(1);
        assertTrue(mockingDetails(delivery).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("sent")), "Sandbox submission failed");
    }

    @Test void applicationMailHandlerSubmitsSetupResetAndRecoveryToSandbox() throws InterruptedException {
        var smtp=sandbox();
        var resolver=new ClassLoaderTemplateResolver();resolver.setPrefix("templates/");resolver.setSuffix(".html");resolver.setCharacterEncoding("UTF-8");
        var engine=new TemplateEngine();engine.setTemplateResolver(resolver);var queue=mock(AccountMailQueue.class);
        var worker=new AccountMailWorker(queue,mock(JdbcTemplate.class),smtp,new EmailTemplateService(engine),"synthetic@example.test","Redhope","http://127.0.0.1:18081",false);
        long id=1;
        for(String purpose:new String[]{"PASSWORD_SETUP","PASSWORD_RESET","EMAIL_RECOVERY"}) {
            if(id>1) Thread.sleep(11000); // Respect Sandbox SMTP rate limits between synthetic messages.
            var claim=new AccountMailQueue.Claim(id,1,purpose,"synthetic-hash","synthetic-claim","sealed","en",LocalDateTime.now(java.time.ZoneOffset.UTC).plusMinutes(5));
            when(queue.claim(id)).thenReturn(claim);when(queue.payload(claim)).thenReturn(new AccountMailQueue.Payload("synthetic@example.test","TEST_ONLY"));
            worker.deliver(id);verify(queue).sent(claim);System.out.println("Synthetic account handler SMTP accepted for "+purpose+"; inbox arrival unverified.");id++;
        }
    }
}
