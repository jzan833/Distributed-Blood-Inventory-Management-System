package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.*;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

/** Stores only generic status codes and source identifiers, never clinical text or account tokens. */
@Service
@Transactional
public class NotificationOutboxService {
    public enum Kind { REQUEST, DONATION, URGENT, REMINDER, SUPPORT }
    public record Preferences(boolean urgent, boolean reminder, String language) {}
    public record Item(long id, Kind kind, long sourceId, String status, String phone, String language,
                       LocalDateTime createdAt, LocalDateTime readAt, String deliveryState) {
        public String path() {
            return switch (kind) {
                case REQUEST -> "/user/requests/" + sourceId;
                case DONATION -> "/user/donations/" + sourceId;
                case URGENT -> status.equals("LEGACY_RETIRED") ? "/urgent-needs" : "/urgent-needs/" + sourceId;
                case REMINDER -> "/user/donate-blood";
                case SUPPORT -> (status.equals("HOSPITAL_RESPONSE_AVAILABLE") ? "/hospital" : "/user")
                        + "/support/responses/" + sourceId;
            };
        }
        public boolean optional() { return kind == Kind.URGENT || kind == Kind.REMINDER; }
    }
    private final JdbcTemplate jdbc;
    public NotificationOutboxService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Must join the source event transaction: rollback removes both website and email work. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(long userId, String eventKey, Kind kind, long sourceId, String status, String phone) {
        if (eventKey == null || !eventKey.matches("[A-Za-z0-9:_-]{1,160}") || kind == null || sourceId <= 0 ||
                status == null || !status.matches("[A-Z0-9_:]{1,64}")) throw new IllegalArgumentException("Invalid notification event.");
        if (kind == Kind.REQUEST) RequestStatus.valueOf(status);
        if (kind == Kind.URGENT && !publicationKey(eventKey,sourceId)) throw new IllegalArgumentException("Urgent alerts require a reviewed announcement publication key.");
        if (kind == Kind.DONATION) {
            String[] parts = status.split(":", -1);
            if (parts.length != 2) throw new IllegalArgumentException("Invalid donation status.");
            DonationStatus.valueOf(parts[0]); DonationCheckResult.valueOf(parts[1]);
        }
        if (kind == Kind.URGENT && !status.equals("PUBLISHED") || kind == Kind.REMINDER && !status.equals("REMINDER") ||
                kind == Kind.SUPPORT && !List.of("RESPONSE_AVAILABLE","HOSPITAL_RESPONSE_AVAILABLE").contains(status)) throw new IllegalArgumentException("Invalid notification purpose.");
        // Shared recipient lock serializes consent changes and deduplicated publication delivery.
        var active = jdbc.queryForList("SELECT status, role_id FROM users WHERE id=? FOR UPDATE", userId);
        if (active.isEmpty() || !"ACTIVE".equals(active.get(0).get("status"))) return;
        if (kind != Kind.SUPPORT && !"ROLE_USER".equals(active.get(0).get("role_id"))) return;
        if (kind == Kind.SUPPORT && !List.of("ROLE_USER","ROLE_HOSPITAL_ADMIN").contains(active.get(0).get("role_id"))) return;
        Preferences prefs = preferencesFor(userId);
        if (kind == Kind.URGENT && !prefs.urgent() || kind == Kind.REMINDER && !prefs.reminder()) return;
        if (phone != null && !phone.matches("[+0-9() .-]{3,20}")) phone = null;
        jdbc.update("INSERT INTO notifications (recipient_id,event_key,kind,source_id,status_code,contact_phone,language,created_at) " +
                "VALUES (?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",
                userId, eventKey, kind.name(), sourceId, status, phone, prefs.language(), LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public Preferences preferences(User actor) { activeActor(actor); return preferencesFor(actor.getId()); }
    Preferences preferencesFor(long userId) {
        var rows = jdbc.query("SELECT urgent_opt_in,reminder_opt_in,language FROM notification_preferences WHERE user_id=?",
                (rs, n) -> new Preferences(rs.getBoolean(1),rs.getBoolean(2),rs.getString(3)), userId);
        return rows.isEmpty() ? new Preferences(false,false,"en") : rows.get(0);
    }
    public void updatePreferences(User actor, boolean urgent, boolean reminder, String language) {
        activeActor(actor);
        if (!("en".equals(language) || "my".equals(language))) throw new IllegalArgumentException("Choose English or Burmese.");
        if (actor.getRole() != Role.ROLE_USER) { urgent=false;reminder=false; }
        jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", Long.class, actor.getId());
        jdbc.update("INSERT INTO notification_preferences (user_id,urgent_opt_in,reminder_opt_in,language,updated_at) VALUES (?,?,?,?,?) " +
                "ON DUPLICATE KEY UPDATE urgent_opt_in=VALUES(urgent_opt_in),reminder_opt_in=VALUES(reminder_opt_in),language=VALUES(language),updated_at=VALUES(updated_at)",
                actor.getId(), urgent, reminder, language, LocalDateTime.now());
        // Suppress queued optional emails on withdrawal. Never resurrect previously suppressed work.
        if (!urgent) suppress(actor.getId(), Kind.URGENT);
        if (!reminder) suppress(actor.getId(), Kind.REMINDER);
    }
    private void suppress(long id, Kind kind) {
        jdbc.update("UPDATE notifications SET delivery_state='SUPPRESSED',failure_code='OPTED_OUT' WHERE recipient_id=? AND kind=? AND delivery_state IN ('PENDING','FAILED')", id, kind.name());
    }
    @Transactional(readOnly = true)
    public List<Item> inbox(User actor) {
        activeActor(actor);
        return jdbc.query("SELECT * FROM notifications WHERE recipient_id=? ORDER BY id DESC LIMIT 100", (rs,n) -> item(rs), actor.getId());
    }
    @Transactional(readOnly = true)
    public long unreadCount(User actor) {
        activeActor(actor);
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE recipient_id=? AND read_at IS NULL", Long.class, actor.getId());
    }
    @Transactional(readOnly = true)
    public List<Item> preview(User actor) {
        activeActor(actor);
        return jdbc.query("SELECT * FROM notifications WHERE recipient_id=? ORDER BY id DESC LIMIT 5", (rs,n) -> item(rs), actor.getId());
    }
    public void markRead(long id, User actor) {
        activeActor(actor);
        if (jdbc.update("UPDATE notifications SET read_at=COALESCE(read_at,?) WHERE id=? AND recipient_id=?", LocalDateTime.now(), id, actor.getId()) != 1)
            throw new AccessDeniedException("Notification is private.");
    }
    public record Delivery(long id, String kind, String state, int attempts, String failureCode, LocalDateTime createdAt) {}
    @Transactional(readOnly = true)
    public List<Delivery> problems(User actor) {
        superAdmin(actor);
        // No recipient, medical status, source ID, message, private link, or evidence in operator views.
        return jdbc.query("SELECT id,kind,delivery_state,attempts,failure_code,created_at FROM notifications WHERE delivery_state IN ('FAILED','UNKNOWN','SENDING','PENDING') ORDER BY id DESC LIMIT 100",
                (rs,n) -> new Delivery(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getString(5),rs.getTimestamp(6).toLocalDateTime()));
    }
    public void retry(long id, User actor, String reason) {
        superAdmin(actor);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) throw new IllegalArgumentException("Enter an operational retry reason of up to 500 characters.");
        // Lock recipient before notification, consistently with consent updates/worker claims.
        var recipients = jdbc.queryForList("SELECT recipient_id FROM notifications WHERE id=?", Long.class, id);
        if (recipients.isEmpty()) throw new IllegalArgumentException("Delivery not found.");
        long recipient = recipients.get(0);
        jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", Long.class, recipient);
        var rows = jdbc.queryForList("SELECT kind,delivery_state,event_key,source_id FROM notifications WHERE id=? FOR UPDATE", id);
        String state = (String) rows.get(0).get("delivery_state"); Kind kind = Kind.valueOf((String)rows.get(0).get("kind"));
        if (kind == Kind.URGENT && !publicationKey((String)rows.get(0).get("event_key"),((Number)rows.get(0).get("source_id")).longValue()))
            throw new IllegalArgumentException("Legacy request alerts are retired. Use a reviewed hospital announcement.");
        if (!state.equals("FAILED") && !state.equals("UNKNOWN")) throw new IllegalArgumentException("Only failed or uncertain deliveries may be retried.");
        Preferences prefs = preferencesFor(recipient);
        if (kind == Kind.URGENT && !prefs.urgent() || kind == Kind.REMINDER && !prefs.reminder())
            throw new IllegalArgumentException("Recipient has not opted in.");
        jdbc.update("UPDATE notifications SET delivery_state='PENDING',failure_code=NULL,claimed_at=NULL,claim_token=NULL WHERE id=?", id);
        jdbc.update("INSERT INTO notification_delivery_audit (notification_id,actor_id,action,reason,created_at) VALUES (?,?,?,?,?)",
                id, actor.getId(), state.equals("UNKNOWN") ? "RETRY_UNCERTAIN" : "RETRY", reason.trim(), LocalDateTime.now());
        AdminActivity.record(jdbc,actor.getId(),"NOTIFICATION_RETRY",id,"Delivery retry / " + state);
    }
    static Item item(java.sql.ResultSet rs) throws java.sql.SQLException {
        Kind kind=Kind.valueOf(rs.getString("kind"));long source=rs.getLong("source_id");
        String status=kind==Kind.URGENT && !publicationKey(rs.getString("event_key"),source)?"LEGACY_RETIRED":rs.getString("status_code");
        return new Item(rs.getLong("id"),kind,source,status,
                rs.getString("contact_phone"),rs.getString("language"),rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toLocalDateTime(),rs.getString("delivery_state"));
    }
    static boolean publicationKey(String eventKey,long source) { return eventKey!=null && eventKey.matches("urgent:"+source+":[1-9][0-9]*"); }
    private void activeActor(User actor) {
        if (actor == null || actor.getId() == null || actor.getRole() == null || actor.getStatus() != UserStatus.ACTIVE) throw new AccessDeniedException("Active account required.");
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND status='ACTIVE' AND role_id=?", Integer.class, actor.getId(), actor.getRole().name());
        if (count == null || count != 1) throw new AccessDeniedException("Account unavailable.");
    }
    private void superAdmin(User actor) { activeActor(actor); if (actor.getRole() != Role.ROLE_SUPER_ADMIN) throw new AccessDeniedException("Super admin required."); }
    public void requireSuperAdmin(User actor) { superAdmin(actor); }

    /** T14 calls this inside its authorized response transaction; never pass support/medical text. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void supportResponse(long responseId,long ownerId) {
        if (responseId<=0) throw new IllegalArgumentException("Response ID required.");
        var roles=jdbc.queryForList("SELECT role_id FROM users WHERE id=? AND status='ACTIVE' AND role_id IN ('ROLE_USER','ROLE_HOSPITAL_ADMIN') FOR UPDATE",String.class,ownerId);
        if (roles.isEmpty()) throw new IllegalArgumentException("Support owner unavailable.");
        enqueue(ownerId,"support-response:"+responseId,Kind.SUPPORT,responseId,
                "ROLE_HOSPITAL_ADMIN".equals(roles.get(0))?"HOSPITAL_RESPONSE_AVAILABLE":"RESPONSE_AVAILABLE",null);
    }
}
