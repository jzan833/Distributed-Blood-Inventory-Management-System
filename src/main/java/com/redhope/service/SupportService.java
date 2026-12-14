package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.Role;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class SupportService {
    public enum Topic { ACCOUNT, DELIVERY, REQUEST_DELAY, DONATION_DELAY, WEBSITE }
    public enum FollowUp { STILL_WAITING, NEED_HELP }
    private final JdbcTemplate db;
    private final NotificationOutboxService outbox;

    public SupportService(JdbcTemplate db, NotificationOutboxService outbox) {
        this.db = db;
        this.outbox = outbox;
    }

    private boolean admin(User actor) {
        if (actor == null || actor.getId() == null || actor.getRole() == null) throw denied();
        OperationsService.require(actor, actor.getRole());
        return actor.getRole() == Role.ROLE_SUPER_ADMIN;
    }

    private AccessDeniedException denied() {
        return new AccessDeniedException("Private support conversation.");
    }

    public List<Map<String,Object>> tickets(User actor) {
        String fields = "SELECT id,topic,answered,updated_at FROM support_tickets ";
        return admin(actor)
                ? db.queryForList(fields + "ORDER BY answered,updated_at DESC,id DESC")
                : db.queryForList(fields + "WHERE owner_id=? ORDER BY updated_at DESC,id DESC", actor.getId());
    }

    private Map<String,Object> ticket(User actor, long id, boolean lock) {
        boolean staff = admin(actor);
        var rows = db.queryForList("SELECT id,owner_id,topic,answered,updated_at FROM support_tickets WHERE id=?"
                + (lock ? " FOR UPDATE" : ""), id);
        if (rows.isEmpty() || (!staff && !actor.getId().equals(rows.get(0).get("owner_id")))) throw denied();
        return rows.get(0);
    }

    public Map<String,Object> conversation(User actor, long id) {
        var details = new java.util.HashMap<>(ticket(actor,id,false));
        details.remove("owner_id");
        return Map.of("ticket", details, "messages", db.queryForList("""
                SELECT action,response,created_at FROM support_messages WHERE ticket_id=? ORDER BY id
                """, id));
    }

    public long responseTicket(User actor, long responseId) {
        if (admin(actor)) throw denied();
        var ids = db.queryForList("""
                SELECT t.id FROM support_tickets t JOIN support_messages m ON m.ticket_id=t.id
                WHERE m.id=? AND m.action='REPLY' AND t.owner_id=?
                """, Long.class, responseId, actor.getId());
        if (ids.isEmpty()) throw denied();
        return ids.get(0);
    }

    private long lastId() {
        return Objects.requireNonNull(db.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
    }

    public long open(User actor, Topic topic) {
        if (admin(actor)) throw denied();
        db.update("INSERT INTO support_tickets(owner_id,topic,updated_at) VALUES (?,?,?)",
                actor.getId(), topic.name(), LocalDateTime.now(OperationsService.MYANMAR));
        long id = lastId();
        append(actor,id,"OPEN",null);
        return id;
    }

    public void followUp(User actor, long id, FollowUp action) {
        if (admin(actor)) throw denied();
        ticket(actor,id,true);
        append(actor,id,action.name(),null);
    }

    public void reply(User actor, long id, String response) {
        if (!admin(actor)) throw denied();
        if (response == null || response.isBlank() || response.length() > 1500)
            throw new IllegalArgumentException("Invalid response.");
        var ticket = ticket(actor,id,true);
        long message = append(actor,id,"REPLY",response.strip());
        AdminActivity.record(db,actor.getId(),"SUPPORT_REPLY",id,(String)ticket.get("topic"));
        outbox.supportResponse(message,(Long)ticket.get("owner_id"));
    }

    private long append(User actor, long id, String action, String response) {
        var now = LocalDateTime.now(OperationsService.MYANMAR);
        db.update("INSERT INTO support_messages(ticket_id,actor_id,action,response,created_at) VALUES (?,?,?,?,?)",
                id,actor.getId(),action,response,now);
        long message = lastId();
        db.update("UPDATE support_tickets SET answered=?,updated_at=? WHERE id=?", response != null,now,id);
        return message;
    }
}
