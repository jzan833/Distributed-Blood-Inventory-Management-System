package com.redhope.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.redhope.entity.User;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Durable account delivery with protected payloads; recipient -> delivery -> token lock order. */
@Service
@Transactional
public class AccountMailQueue {
    public record Payload(String address,String token) {
        @Override public String toString() { return "Protected account mail payload"; }
    }
    public record Claim(long id,long userId,String purpose,String tokenHash,String claimToken,String sealedPayload,
                        String language,LocalDateTime expiresAt) {
        @Override public String toString() { return "Account mail claim #"+id; }
    }
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AccountMailProtection protection;
    private final NotificationOutboxService notifications;
    public AccountMailQueue(JdbcTemplate jdbc,ObjectMapper json,AccountMailProtection protection,NotificationOutboxService notifications) {
        this.jdbc=jdbc;this.json=json;this.protection=protection;this.notifications=notifications;
    }
    static String context(long user,String purpose,String hash) { return "account-mail:v1:"+user+":"+purpose+":"+hash; }
    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(long userId,String address,String token,AccountActionTokenService.Purpose purpose) {
        if (purpose==null || token==null || !token.matches("[A-Za-z0-9_-]{43}") || address==null || address.contains("\r") || address.contains("\n"))
            throw new IllegalArgumentException("Invalid account mail.");
        String hash=AccountActionTokenService.hash(token);
        var users=jdbc.queryForList("SELECT email,status FROM users WHERE id=? FOR UPDATE",userId);
        if (users.isEmpty() || !"ACTIVE".equals(users.get(0).get("status")) || !validToken(userId,hash,purpose.name()))
            throw new IllegalArgumentException("Account action is unavailable.");
        if (!authorizedAddress(userId,hash,purpose.name(),address,(String)users.get(0).get("email")))
            throw new IllegalArgumentException("Account mail destination changed.");
        String sealed;
        try { sealed=protection.seal(json.writeValueAsString(new Payload(address,token)),context(userId,purpose.name(),hash)); }
        catch (Exception ex) { throw new IllegalStateException("Account mail protection failed."); }
        jdbc.update("INSERT INTO account_mail_outbox (user_id,token_hash,purpose,sealed_payload,created_at) VALUES (?,?,?,?,?)",
                userId,hash,purpose.name(),sealed,LocalDateTime.now());
    }
    public Claim claim(long id) {
        var ids=jdbc.queryForList("SELECT user_id FROM account_mail_outbox WHERE id=?",Long.class,id);
        if (ids.isEmpty()) return null;
        long userId=ids.get(0);
        var users=jdbc.queryForList("SELECT email,status FROM users WHERE id=? FOR UPDATE",userId);
        var rows=jdbc.queryForList("SELECT * FROM account_mail_outbox WHERE id=? FOR UPDATE",id);
        if (rows.isEmpty() || !"PENDING".equals(rows.get(0).get("delivery_state"))) return null;
        var row=rows.get(0);String hash=(String)row.get("token_hash"),purpose=(String)row.get("purpose");
        if (users.isEmpty() || !"ACTIVE".equals(users.get(0).get("status")) || !validToken(userId,hash,purpose)) {
            suppress(id);return null;
        }
        String claimToken=UUID.randomUUID().toString();
        jdbc.update("UPDATE account_mail_outbox SET delivery_state='SENDING',attempts=attempts+1,claim_token=?,claimed_at=?,failure_code=NULL WHERE id=?",
                claimToken,LocalDateTime.now(),id);
        var expiry=jdbc.queryForObject("SELECT expires_at FROM account_action_tokens WHERE token_hash=?",java.sql.Timestamp.class,hash);
        return new Claim(id,userId,purpose,hash,claimToken,(String)row.get("sealed_payload"),notifications.preferencesFor(userId).language(),expiry.toLocalDateTime());
    }
    /** No payload or raw exceptions escape to logs/operator pages. */
    public Payload payload(Claim claim) {
        try {
            var payload=json.readValue(protection.open(claim.sealedPayload(),context(claim.userId(),claim.purpose(),claim.tokenHash())),Payload.class);
            if (!claim.tokenHash().equals(AccountActionTokenService.hash(payload.token()))) throw new IllegalArgumentException();
            var users=jdbc.queryForList("SELECT email,status FROM users WHERE id=?",claim.userId());
            if (users.isEmpty() || !"ACTIVE".equals(users.get(0).get("status")) || !validToken(claim.userId(),claim.tokenHash(),claim.purpose()) ||
                    !authorizedAddress(claim.userId(),claim.tokenHash(),claim.purpose(),payload.address(),(String)users.get(0).get("email")))
                throw new IllegalArgumentException();
            return payload;
        } catch (Exception ex) { throw new IllegalStateException("Account action is unavailable or cannot be decrypted."); }
    }
    private boolean authorizedAddress(long user,String hash,String purpose,String address,String currentEmail) {
        if (!"EMAIL_RECOVERY".equals(purpose)) return address.equalsIgnoreCase(currentEmail);
        return Integer.valueOf(1).equals(jdbc.queryForObject("SELECT COUNT(*) FROM super_admin_recovery WHERE token_hash=? AND user_id=? AND replacement_email=? AND completed_at IS NULL",
                Integer.class,hash,user,address));
    }
    private boolean validToken(long user,String hash,String purpose) {
        return Integer.valueOf(1).equals(jdbc.queryForObject("SELECT COUNT(*) FROM account_action_tokens WHERE user_id=? AND token_hash=? AND purpose=? AND consumed_at IS NULL AND expires_at>?",
                Integer.class,user,hash,purpose,LocalDateTime.now(ZoneOffset.UTC)));
    }
    private void suppress(long id) {
        jdbc.update("UPDATE account_mail_outbox SET delivery_state='SUPPRESSED',failure_code='ACCOUNT_ACTION_INVALID',sealed_payload=NULL WHERE id=?",id);
    }
    public void sent(Claim claim) {
        jdbc.update("UPDATE account_mail_outbox SET delivery_state='SENT',sent_at=?,sealed_payload=NULL,failure_code=NULL WHERE id=? AND claim_token=? AND delivery_state='SENDING'",
                LocalDateTime.now(),claim.id(),claim.claimToken());
    }
    public void failed(Claim claim,boolean uncertain,String code) {
        jdbc.update("UPDATE account_mail_outbox SET delivery_state=?,failure_code=? WHERE id=? AND claim_token=? AND delivery_state='SENDING'",
                uncertain?"UNKNOWN":"FAILED",code,claim.id(),claim.claimToken());
    }
    public void recoverInterrupted() {
        jdbc.update("UPDATE account_mail_outbox SET delivery_state='UNKNOWN',failure_code='WORKER_INTERRUPTED' WHERE delivery_state='SENDING' AND claimed_at<?",LocalDateTime.now().minusMinutes(10));
        // Expired/consumed credentials are not useful for retries; discard their ciphertext, retain metadata/audit.
        jdbc.update("UPDATE account_mail_outbox m JOIN account_action_tokens t ON t.token_hash=m.token_hash SET m.sealed_payload=NULL,"+
                "m.delivery_state=CASE WHEN m.delivery_state IN ('PENDING','FAILED') THEN 'SUPPRESSED' ELSE m.delivery_state END "+
                "WHERE m.delivery_state<>'SENDING' AND m.sealed_payload IS NOT NULL AND (t.expires_at<=? OR t.consumed_at IS NOT NULL)",LocalDateTime.now(ZoneOffset.UTC));
    }
    @Transactional(readOnly=true)
    public List<NotificationOutboxService.Delivery> problems(User actor) {
        notifications.requireSuperAdmin(actor);
        return jdbc.query("SELECT id,purpose,delivery_state,attempts,failure_code,created_at FROM account_mail_outbox WHERE delivery_state IN ('PENDING','SENDING','FAILED','UNKNOWN') ORDER BY id DESC LIMIT 100",
                (rs,n)->new NotificationOutboxService.Delivery(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getString(5),rs.getTimestamp(6).toLocalDateTime()));
    }
    public void retry(long id,User actor,String reason) {
        notifications.requireSuperAdmin(actor);
        if (reason==null || reason.isBlank() || reason.trim().length()>500) throw new IllegalArgumentException("Enter an operational retry reason of up to 500 characters.");
        var ids=jdbc.queryForList("SELECT user_id FROM account_mail_outbox WHERE id=?",Long.class,id);
        if (ids.isEmpty()) throw new IllegalArgumentException("Delivery not found.");
        long user=ids.get(0);
        var status=jdbc.queryForObject("SELECT status FROM users WHERE id=? FOR UPDATE",String.class,user);
        var row=jdbc.queryForMap("SELECT * FROM account_mail_outbox WHERE id=? FOR UPDATE",id);
        String state=(String)row.get("delivery_state");
        if (!List.of("FAILED","UNKNOWN").contains(state)) throw new IllegalArgumentException("Only failed or uncertain deliveries may be retried.");
        if (!"ACTIVE".equals(status) || row.get("sealed_payload")==null || !validToken(user,(String)row.get("token_hash"),(String)row.get("purpose")))
            throw new IllegalArgumentException("Account action expired or is no longer valid. Request a new link.");
        jdbc.update("UPDATE account_mail_outbox SET delivery_state='PENDING',failure_code=NULL,claim_token=NULL,claimed_at=NULL WHERE id=?",id);
        jdbc.update("INSERT INTO account_mail_delivery_audit (delivery_id,actor_id,action,reason,created_at) VALUES (?,?,?,?,?)",
                id,actor.getId(),state.equals("UNKNOWN")?"RETRY_UNCERTAIN":"RETRY",reason.trim(),LocalDateTime.now());
    }
}
