package com.redhope.service;

import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class NotificationWorker {
    private final JdbcTemplate jdbc;
    private final NotificationDeliveryService delivery;
    private final NotificationEmailRenderer renderer;
    private final JavaMailSender mail;
    private final String from,fromName;
    private final boolean enabled;
    public NotificationWorker(JdbcTemplate jdbc, NotificationDeliveryService delivery, NotificationEmailRenderer renderer,
            JavaMailSender mail, @Value("${spring.mail.from.address}") String from,
            @Value("${spring.mail.from.name:Redhope}") String fromName,
            @Value("${redhope.notifications.workflow-worker-enabled:${redhope.notifications.worker-enabled:false}}") boolean enabled) {
        this.jdbc=jdbc;this.delivery=delivery;this.renderer=renderer;this.mail=mail;this.from=from;this.fromName=fromName;this.enabled=enabled;
    }
    @Scheduled(fixedDelayString="${redhope.notifications.poll-ms:30000}")
    public void poll() {
        if (!enabled) return;
        delivery.recoverInterrupted();
        for (long id : jdbc.queryForList("SELECT id FROM notifications WHERE delivery_state='PENDING' ORDER BY id LIMIT 20",Long.class)) deliver(id);
    }
    public void deliver(long id) {
        var claim=delivery.claim(id); if (claim==null) return;
        jakarta.mail.internet.MimeMessage message;
        try {
            var rendered=renderer.render(claim.item()); message=mail.createMimeMessage();
            var helper=new MimeMessageHelper(message,true,StandardCharsets.UTF_8.name());
            helper.setFrom(new jakarta.mail.internet.InternetAddress(from,fromName,StandardCharsets.UTF_8.name()));helper.setTo(claim.address());helper.setSubject(rendered.subject());helper.setText(rendered.text(),rendered.html());
            message.setHeader("X-RedHope-Notification-ID",Long.toString(id));
        } catch (Exception ex) { delivery.failed(claim,false); return; }
        try { mail.send(message); }
        catch (Exception ex) { delivery.failed(claim,true,MailFailureCode.classify(ex)); return; }
        // A failure here leaves SENDING; recovery marks UNKNOWN, never automatically duplicates SMTP.
        delivery.sent(claim);
    }
}
