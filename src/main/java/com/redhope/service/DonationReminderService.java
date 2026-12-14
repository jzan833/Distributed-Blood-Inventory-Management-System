package com.redhope.service;

import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One reminder per recorded donation. The submission interval is independent. */
@Service
public class DonationReminderService {
    private final JdbcTemplate jdbc;
    private final NotificationOutboxService outbox;
    private final boolean enabled;
    private static final int MONTHS = 4;

    public DonationReminderService(JdbcTemplate jdbc, NotificationOutboxService outbox,
            @Value("${redhope.notifications.workflow-worker-enabled:${redhope.notifications.worker-enabled:false}}") boolean enabled) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${redhope.reminders.poll-ms:3600000}")
    @Transactional
    public void poll() {
        if (!enabled) return;
        var today = LocalDate.now();
        // Lock the same user rows as donation completion and consent changes.
        var candidates = jdbc.query("""
                SELECT u.id, u.last_donation_date FROM users u
                JOIN notification_preferences p ON p.user_id=u.id
                WHERE u.role_id='ROLE_USER' AND u.status='ACTIVE' AND p.reminder_opt_in
                  AND DATE_ADD(u.last_donation_date, INTERVAL ? MONTH) <= ?
                  AND NOT EXISTS (SELECT 1 FROM notifications n WHERE n.recipient_id=u.id
                      AND n.event_key=CONCAT('donation-reminder:',u.last_donation_date))
                ORDER BY u.id LIMIT 100 FOR UPDATE
                """, (rs,n) -> new Candidate(rs.getLong(1),rs.getDate(2).toLocalDate()), MONTHS,today);
        candidates.forEach(c -> remind(c,today));
    }

    record Candidate(long userId, LocalDate lastDonation) {}

    void remind(Candidate candidate, LocalDate today) {
        LocalDate last = candidate.lastDonation();
        if (!enabled || last == null || today.isBefore(last.plusMonths(MONTHS))) return;
        outbox.enqueue(candidate.userId(), "donation-reminder:" + last,
                NotificationOutboxService.Kind.REMINDER, candidate.userId(), "REMINDER", null);
    }
}
