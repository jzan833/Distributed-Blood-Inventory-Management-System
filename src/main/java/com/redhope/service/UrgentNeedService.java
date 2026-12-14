package com.redhope.service;

import com.redhope.dto.request.UrgentNeedForm;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Hospital lock -> announcement lock -> recipient locks, all in the source transaction. */
@Service
@Transactional
public class UrgentNeedService {
    public record Need(long id, long hospitalId, String hospitalName, String phone, String address,
            BloodType bloodType, int quantity, LocalDate neededDate, String message, String scope,
            String region, String township, int validityHours, String state, LocalDateTime publishedAt,
            LocalDateTime expiresAt, LocalDateTime lastSentAt, int sendSequence) {
        public String statusAt(LocalDateTime now) {
            if ("CLOSED".equals(state)) return "CLOSED";
            if ("PUBLISHED".equals(state) && !expiresAt.isAfter(now)) return "EXPIRED";
            return state;
        }
        public String path() { return "/urgent-needs/"+id; }
    }
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final HospitalRepository hospitals;
    private final NotificationOutboxService outbox;
    private final Clock clock;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;
    @Autowired
    public UrgentNeedService(JdbcTemplate jdbc, UserRepository users, HospitalRepository hospitals, NotificationOutboxService outbox) {
        this(jdbc,users,hospitals,outbox,Clock.systemDefaultZone());
    }
    UrgentNeedService(JdbcTemplate jdbc, UserRepository users, HospitalRepository hospitals, NotificationOutboxService outbox, Clock clock) {
        this.jdbc=jdbc;this.users=users;this.hospitals=hospitals;this.outbox=outbox;this.clock=clock;
    }
    private static final String SELECT = "SELECT n.*,h.name hospital_name,h.contact_phone,h.address FROM urgent_needs n JOIN hospitals h ON h.id=n.hospital_id ";
    public LocalDateTime now() { return LocalDateTime.now(clock); }
    private Hospital hospital(User actor, boolean lock) {
        if (actor==null || actor.getId()==null) throw new AccessDeniedException("Hospital admin required.");
        User current=users.findById(actor.getId()).orElseThrow(()->new AccessDeniedException("Account unavailable."));
        if (current.getStatus()!=UserStatus.ACTIVE || current.getRole()!=Role.ROLE_HOSPITAL_ADMIN || current.getHospitalId()==null)
            throw new AccessDeniedException("Hospital admin required.");
        Hospital h=(lock?hospitals.findLockedById(current.getHospitalId()):hospitals.findById(current.getHospitalId()))
                .orElseThrow(()->new AccessDeniedException("Hospital unavailable."));
        if (lock) {
            refreshLocked(h);
            current=users.findLockedById(actor.getId()).orElseThrow(()->new AccessDeniedException("Account unavailable."));
            refreshLocked(current);
            if (current.getStatus()!=UserStatus.ACTIVE || current.getRole()!=Role.ROLE_HOSPITAL_ADMIN || !h.getId().equals(current.getHospitalId()))
                throw new AccessDeniedException("Active hospital owner required.");
        }
        if (h.getStatus()!=HospitalStatus.ACTIVE) throw new AccessDeniedException("Active hospital required.");
        return h;
    }
    public long draft(UrgentNeedForm form, User actor) {
        Hospital h=hospital(actor,true);
        if (form.getBloodType()==null || form.getQuantity()==null || form.getQuantity()<1 || form.getNeededDate()==null || form.getNeededDate().isBefore(now().toLocalDate()))
            throw new IllegalArgumentException("Choose blood type, positive quantity and a needed date of today or later.");
        String message=required(form.getMessage(),500);
        if (!List.of("REGION","TOWNSHIP").contains(Objects.toString(form.getScope(),""))) throw new IllegalArgumentException("Choose region or township targeting.");
        String region=required(h.getRegion(),100);
        String township="TOWNSHIP".equals(form.getScope())?required(h.getTownship(),100):null;
        int hours=form.getValidityHours()==null?24:form.getValidityHours();
        if (hours<1) throw new IllegalArgumentException("Validity must be a positive number of hours.");
        // Check overflow before inserting, including an explicit user-supplied validity.
        if (now().plusHours(hours).getYear()>9999) throw new IllegalArgumentException("Validity exceeds the supported calendar range.");
        var key=new GeneratedKeyHolder();
        jdbc.update(connection->{
            var ps=connection.prepareStatement("INSERT INTO urgent_needs (hospital_id,blood_type,quantity,needed_date,message,target_scope,target_region,target_township,validity_hours,created_at) VALUES (?,?,?,?,?,?,?,?,?,?)", java.sql.Statement.RETURN_GENERATED_KEYS);
            Object[] values={h.getId(),form.getBloodType().name(),form.getQuantity(),form.getNeededDate(),message,form.getScope(),region,township,hours,now()};
            for(int i=0;i<values.length;i++) ps.setObject(i+1,values[i]);
            return ps;
        },key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }
    public void publish(long id, User actor) {
        Hospital h=hospital(actor,true);Need n=owned(id,h,true);
        if (!"DRAFT".equals(n.state())) return; // Repeated POST/restart cannot re-publish or resurrect.
        if (n.neededDate().isBefore(now().toLocalDate())) throw new IllegalArgumentException("Needed date has passed. Create a new draft.");
        LocalDateTime time=now();
        jdbc.update("UPDATE urgent_needs SET state='PUBLISHED',published_at=?,expires_at=?,last_sent_at=?,send_sequence=1 WHERE id=?",time,time.plusHours(n.validityHours()),time,id);
        notifyRecipients(n,1);
    }
    public void resend(long id, User actor) {
        Hospital h=hospital(actor,true);Need n=owned(id,h,true);LocalDateTime time=now();
        if (!"PUBLISHED".equals(n.statusAt(time))) throw new IllegalArgumentException("Only an active need can be resent.");
        if (time.isBefore(n.lastSentAt().plusHours(6))) throw new IllegalArgumentException("Wait at least six hours since the last send.");
        int sequence=Math.addExact(n.sendSequence(),1);
        jdbc.update("UPDATE urgent_needs SET last_sent_at=?,send_sequence=? WHERE id=?",time,sequence,id);
        notifyRecipients(n,sequence);
    }
    public void close(long id, User actor) {
        Hospital h=hospital(actor,true);Need n=owned(id,h,true);
        if (!"PUBLISHED".equals(n.statusAt(now()))) throw new IllegalArgumentException("Only an active need can be closed.");
        jdbc.update("UPDATE urgent_needs SET state='CLOSED',closed_at=? WHERE id=?",now(),id);
        jdbc.update("UPDATE notifications SET delivery_state='SUPPRESSED',failure_code='NEED_INACTIVE' WHERE kind='URGENT' AND source_id=? AND delivery_state IN ('PENDING','FAILED')",id);
    }
    private void notifyRecipients(Need n,int sequence) {
        // Query in stable order; outbox rechecks persisted consent while holding each recipient lock.
        var ids=jdbc.queryForList("SELECT u.id FROM users u JOIN notification_preferences p ON p.user_id=u.id WHERE u.role_id='ROLE_USER' AND u.status='ACTIVE' AND p.urgent_opt_in=TRUE AND u.blood_type=? AND LOWER(TRIM(u.region))=LOWER(?)"+
                ("TOWNSHIP".equals(n.scope())?" AND LOWER(TRIM(u.township))=LOWER(?)":"")+" ORDER BY u.id",Long.class,
                "TOWNSHIP".equals(n.scope())?new Object[]{n.bloodType().name(),n.region(),n.township()}:new Object[]{n.bloodType().name(),n.region()});
        for(long userId:ids) {
            jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE",Long.class,userId);
            User recipient=users.findById(userId).orElse(null);
            if (recipient!=null) refreshLocked(recipient);
            if (matches(n,recipient)) outbox.enqueue(userId,"urgent:"+n.id()+":"+sequence,NotificationOutboxService.Kind.URGENT,n.id(),"PUBLISHED",n.phone());
        }
    }
    public static boolean matches(Need n, User user) {
        return user!=null && user.getStatus()==UserStatus.ACTIVE && user.getRole()==Role.ROLE_USER && user.getBloodType()!=null && user.getBloodType()==n.bloodType() &&
                same(user.getRegion(),n.region()) && (!"TOWNSHIP".equals(n.scope()) || same(user.getTownship(),n.township()));
    }
    private static boolean same(String a,String b) { return a!=null && b!=null && !a.isBlank() && a.trim().equalsIgnoreCase(b.trim()); }
    static String required(String text,int max) {
        if (text==null || text.isBlank() || text.trim().length()>max) throw new IllegalArgumentException("Required text/location is missing or too long. Hospital locations are managed by super admin.");
        return text.trim();
    }
    private void refreshLocked(Object entity) {
        // Controllers/OSIV can have loaded stale state before waiting for a database lock.
        if (entityManager!=null) entityManager.refresh(entity,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
    }
    @Transactional(readOnly=true)
    public List<Need> active() { return jdbc.query(SELECT+"WHERE n.state='PUBLISHED' AND n.expires_at>? AND h.status='ACTIVE' ORDER BY n.id DESC",(rs,row)->map(rs),now()); }
    @Transactional(readOnly=true)
    public List<Need> matching(User actor) {
        if (!outbox.preferences(actor).urgent()) return List.of();
        User current=users.findById(actor.getId()).orElse(null);
        return active().stream().filter(n->matches(n,current)).toList();
    }
    @Transactional(readOnly=true)
    public Need publicNeed(long id) {
        var rows=jdbc.query(SELECT+"WHERE n.id=? AND n.state<>'DRAFT'",(rs,row)->map(rs),id);
        if (rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        return rows.get(0);
    }
    @Transactional(readOnly=true)
    public List<Need> own(User actor) {
        Hospital h=hospital(actor,false);
        return jdbc.query(SELECT+"WHERE n.hospital_id=? ORDER BY n.id DESC LIMIT 100",(rs,row)->map(rs),h.getId());
    }
    @Transactional(readOnly=true)
    public Need review(long id,User actor) { return owned(id,hospital(actor,false),false); }
    private Need owned(long id,Hospital h,boolean lock) {
        var rows=jdbc.query(SELECT+"WHERE n.id=? AND n.hospital_id=?"+(lock?" FOR UPDATE":""),(rs,row)->map(rs),id,h.getId());
        if (rows.isEmpty()) throw new AccessDeniedException("Announcement belongs to another hospital or is unavailable.");
        return rows.get(0);
    }
    private static LocalDateTime time(ResultSet rs,String name) throws SQLException { var t=rs.getTimestamp(name);return t==null?null:t.toLocalDateTime(); }
    private static Need map(ResultSet rs) throws SQLException {
        return new Need(rs.getLong("id"),rs.getLong("hospital_id"),rs.getString("hospital_name"),rs.getString("contact_phone"),rs.getString("address"),
                BloodType.valueOf(rs.getString("blood_type")),rs.getInt("quantity"),rs.getDate("needed_date").toLocalDate(),rs.getString("message"),rs.getString("target_scope"),
                rs.getString("target_region"),rs.getString("target_township"),rs.getInt("validity_hours"),rs.getString("state"),time(rs,"published_at"),time(rs,"expires_at"),time(rs,"last_sent_at"),rs.getInt("send_sequence"));
    }
}
