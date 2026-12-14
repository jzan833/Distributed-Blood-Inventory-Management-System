package com.redhope.service;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.Properties;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;

class AccountMailWorkerTest {
    @Test
    void accountActionEmailUsesThePublicBrandLogoUrlAndSenderName() throws Exception {
        var queue = mock(AccountMailQueue.class);
        var jdbc = mock(JdbcTemplate.class);
        var mail = mock(JavaMailSender.class);
        var templates = mock(EmailTemplateService.class);
        var claim = new AccountMailQueue.Claim(8, 23, "PASSWORD_SETUP", "hash", "claim", "sealed",
                "en", LocalDateTime.of(2026, 12, 14, 12, 0));
        when(queue.claim(8)).thenReturn(claim);
        when(queue.payload(claim)).thenReturn(new AccountMailQueue.Payload("synthetic@example.test", "synthetic-token"));
        when(templates.render(eq("email/notification"), anyMap())).thenReturn("<html>synthetic email</html>");
        when(mail.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));

        var worker = new AccountMailWorker(queue, jdbc, mail, templates, "no-reply@example.test", "Redhope",
                "https://redhope.example", false);
        worker.deliver(8);

        verify(templates).render(eq("email/notification"), argThat(model ->
                "https://redhope.example/images/brand/mark.svg".equals(model.get("logoUrl"))));
        var sent = org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail).send(sent.capture());
        org.junit.jupiter.api.Assertions.assertEquals("Redhope", ((InternetAddress) sent.getValue().getFrom()[0]).getPersonal());
        org.junit.jupiter.api.Assertions.assertEquals("Set your Redhope password · Redhope", sent.getValue().getSubject());
        verify(queue).sent(claim);
        verify(queue, never()).failed(any(), anyBoolean(), anyString());
    }
}
