package com.redhope.service;

import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short, durable claim/result transactions; SMTP never holds database locks. */
@Service
public class NotificationDeliveryService {
    public record Claim(NotificationOutboxService.Item item, String address, String token) {}
    private final JdbcTemplate jdbc;
    private final NotificationOutboxService outbox;
    public NotificationDeliveryService(JdbcTemplate jdbc, NotificationOutboxService outbox) { this.jdbc=jdbc; this.outbox=outbox; }

    @Transactional
    public Claim claim(long id) {
        var recipientIds = jdbc.queryForList("SELECT recipient_id FROM notifications WHERE id=?", Long.class, id);
        if (recipientIds.isEmpty()) return null;
        long recipient = recipientIds.get(0);
        var recipients = jdbc.queryForList("SELECT email,status,role_id FROM users WHERE id=? FOR UPDATE", recipient);
        var items = jdbc.query("SELECT * FROM notifications WHERE id=? FOR UPDATE", (rs,n) -> NotificationOutboxService.item(rs), id);
        if (items.isEmpty() || !items.get(0).deliveryState().equals("PENDING")) return null;
        var item = items.get(0); var account = recipients.get(0); var prefs = outbox.preferencesFor(recipient);
        boolean inactiveNeed = false;
        if (item.kind() == NotificationOutboxService.Kind.URGENT) {
            Integer active = jdbc.queryForObject("SELECT COUNT(*) FROM urgent_needs n JOIN hospitals h ON h.id=n.hospital_id JOIN users u ON u.id=? " +
                    "WHERE n.id=? AND n.state='PUBLISHED' AND n.expires_at>? AND h.status='ACTIVE' AND u.role_id='ROLE_USER' AND u.blood_type=n.blood_type " +
                    "AND LOWER(TRIM(u.region))=LOWER(n.target_region) AND (n.target_scope='REGION' OR LOWER(TRIM(u.township))=LOWER(n.target_township))",
                    Integer.class,recipient,item.sourceId(),LocalDateTime.now());
            inactiveNeed = !"PUBLISHED".equals(item.status()) || active == null || active != 1;
        }
        boolean staleReminder = item.kind() == NotificationOutboxService.Kind.REMINDER &&
                Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM users u JOIN notifications n ON n.recipient_id=u.id
                        WHERE n.id=? AND n.event_key LIKE 'donation-reminder:%'
                        AND (u.last_donation_date IS NULL OR u.role_id <> 'ROLE_USER'
                            OR n.event_key <> CONCAT('donation-reminder:',u.last_donation_date)))
                    """, Boolean.class, id));
        boolean suppressed = !"ACTIVE".equals(account.get("status")) ||
                inactiveNeed || staleReminder ||
                item.kind() == NotificationOutboxService.Kind.URGENT && !prefs.urgent() ||
                item.kind() == NotificationOutboxService.Kind.REMINDER && !prefs.reminder();
        if (suppressed) {
            jdbc.update("UPDATE notifications SET delivery_state='SUPPRESSED',failure_code=? WHERE id=?", inactiveNeed?"NEED_OR_MATCH_INACTIVE":"ACCOUNT_OR_CONSENT", id); return null;
        }
        String token = UUID.randomUUID().toString();
        jdbc.update("UPDATE notifications SET delivery_state='SENDING',attempts=attempts+1,claimed_at=?,claim_token=?,failure_code=NULL WHERE id=?", LocalDateTime.now(),token,id);
        // Re-read language at send time, so pending mail respects a changed language preference.
        item = new NotificationOutboxService.Item(item.id(),item.kind(),item.sourceId(),item.status(),item.phone(),prefs.language(),item.createdAt(),item.readAt(),"SENDING");
        return new Claim(item,(String)account.get("email"),token);
    }
    @Transactional
    public void sent(Claim claim) {
        jdbc.update("UPDATE notifications SET delivery_state='SENT',sent_at=?,failure_code=NULL WHERE id=? AND claim_token=? AND delivery_state='SENDING'",
                LocalDateTime.now(),claim.item().id(),claim.token());
    }
    @Transactional
    public void failed(Claim claim, boolean uncertain) {
        failed(claim,uncertain,uncertain ? "SMTP_OUTCOME_UNCERTAIN" : "PREPARATION_FAILED");
    }
    @Transactional
    public void failed(Claim claim, boolean uncertain,String code) {
        jdbc.update("UPDATE notifications SET delivery_state=?,failure_code=? WHERE id=? AND claim_token=? AND delivery_state='SENDING'",
                uncertain ? "UNKNOWN" : "FAILED",code,claim.item().id(),claim.token());
    }
    @Transactional
    public void recoverInterrupted() {
        // A process may die after SMTP accepted but before SENT commits. Never auto-resend uncertain mail.
        jdbc.update("UPDATE notifications SET delivery_state='UNKNOWN',failure_code='WORKER_INTERRUPTED' WHERE delivery_state='SENDING' AND claimed_at<?", LocalDateTime.now().minusMinutes(10));
    }
}
