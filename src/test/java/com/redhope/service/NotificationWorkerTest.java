package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.Properties;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** No Spring context, network or database. Exercise delivery failure boundaries and actual HTML. */
class NotificationWorkerTest {
    private final NotificationDeliveryService delivery = mock(NotificationDeliveryService.class);
    private final NotificationEmailRenderer renderer = mock(NotificationEmailRenderer.class);
    private final JavaMailSender mail = mock(JavaMailSender.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final NotificationWorker worker = new NotificationWorker(jdbc,delivery,renderer,mail,"synthetic@example.test","Redhope",false);
    private NotificationOutboxService.Item item(String language) {
        return new NotificationOutboxService.Item(7,NotificationOutboxService.Kind.REMINDER,3,"REMINDER",null,
                language,LocalDateTime.now(),null,"SENDING");
    }
    private NotificationDeliveryService.Claim claim() {
        var claim=new NotificationDeliveryService.Claim(item("en"),"recipient@example.test","unique-claim");
        when(delivery.claim(7)).thenReturn(claim);
        when(renderer.render(claim.item())).thenReturn(new NotificationEmailRenderer.Email("RedHope update","Generic text","<p>Generic text</p>"));
        when(mail.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        return claim;
    }
    @Test void disabledPollAndUnclaimableRowsNeverSend() {
        worker.poll();verifyNoInteractions(jdbc,delivery,mail);
        worker.deliver(7);verifyNoInteractions(renderer,mail);verify(delivery,never()).sent(any());
    }
    @Test void templateFailureIsSafelyRetryableWithoutSmtp() {
        var claim=claim();when(renderer.render(claim.item())).thenThrow(new IllegalStateException("private diagnostics"));
        worker.deliver(7);verify(delivery).failed(claim,false);verify(mail,never()).send(any(MimeMessage.class));
        verify(delivery,never()).sent(any());
    }
    @Test void smtpExceptionIsUncertainAndNeverRecordedAsSent() {
        var claim=claim();doThrow(new MailSendException("private diagnostics")).when(mail).send(any(MimeMessage.class));
        worker.deliver(7);verify(delivery).failed(claim,true,"SMTP_OUTCOME_UNCERTAIN");verify(delivery,never()).sent(any());
    }
    @Test void resultCommitFailureDoesNotReclassifyOrRepeatAcceptedMail() {
        var claim=claim();doThrow(new IllegalStateException("Database interrupted")).when(delivery).sent(claim);
        assertThrows(IllegalStateException.class,()->worker.deliver(7));
        verify(mail,times(1)).send(any(MimeMessage.class));verify(delivery,never()).failed(any(),anyBoolean());
    }
    @Test void workflowMailUsesTheConfiguredSenderDisplayName() throws Exception {
        claim();worker.deliver(7);
        var sent=org.mockito.ArgumentCaptor.forClass(MimeMessage.class);verify(mail).send(sent.capture());
        assertEquals("Redhope",((InternetAddress)sent.getValue().getFrom()[0]).getPersonal());
    }
    @Test void realBilingualHtmlIncludesOptionalSettingsAndRejectsUntrustedUrls() {
        var resolver=new ClassLoaderTemplateResolver();resolver.setPrefix("templates/");resolver.setSuffix(".html");resolver.setCharacterEncoding("UTF-8");
        var engine=new TemplateEngine();engine.setTemplateResolver(resolver);var templates=new EmailTemplateService(engine);
        var real=new NotificationEmailRenderer(templates,"https://redhope.example");
        var english=real.render(item("en"));var burmese=real.render(item("my"));
        assertTrue(english.html().contains("lang=\"en\""));assertTrue(burmese.html().contains("lang=\"my\""));
        assertNotEquals(english.subject(),burmese.subject());assertTrue(burmese.text().contains("ဆက်တင်"));
        assertTrue(english.html().contains("https://redhope.example/user/notification-settings"));
        assertTrue(english.html().contains("max-width:620px"));assertTrue(english.html().contains("#b4213b"));
        assertTrue(english.html().contains("https://redhope.example/images/brand/mark.svg"));
        assertTrue(english.html().contains("alt=\"Redhope\""));
        assertTrue(english.html().contains("role=\"presentation\""));
        assertTrue(english.html().contains("name=\"viewport\""));
        assertFalse(english.html().contains("<script"));assertFalse(burmese.html().contains("<script"));
        for (String unsafe : new String[]{"", "http://external.example", "https://user:secret@external.example", "https://external.example?token=secret", "javascript:alert(1)"})
            assertThrows(IllegalStateException.class,()->new NotificationEmailRenderer(templates,unsafe).render(item("en")));
    }
}

