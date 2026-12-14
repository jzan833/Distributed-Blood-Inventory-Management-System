package com.redhope.service;

import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.*;
import com.redhope.repository.HospitalRepository;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@Transactional(readOnly = true)
public class OperationsService {
    private final NamedParameterJdbcTemplate db;
    private final HospitalRepository hospitals;
    private final com.redhope.repository.UserRepository users;
    static final ZoneId MYANMAR = ZoneId.of("Asia/Yangon");
    public OperationsService(NamedParameterJdbcTemplate db, HospitalRepository hospitals, com.redhope.repository.UserRepository users) {
        this.users = users;
        this.db = db;
        this.hospitals = hospitals;
    }

    @Transactional
    public UserStatus changeAccount(User actor, long id, String reason) {
        require(actor, Role.ROLE_SUPER_ADMIN);
        User target = users.findLockedById(id).orElseThrow(() -> new IllegalArgumentException("Account unavailable."));
        if (target.getRole() == Role.ROLE_SUPER_ADMIN)
            throw new IllegalArgumentException("Super admin status cannot be changed.");
        UserStatus status = target.getStatus() == UserStatus.BANNED ? UserStatus.ACTIVE : UserStatus.BANNED;
        AdminActivity.record(db.getJdbcOperations(), actor.getId(), "ACCOUNT_" + status, id, reason);
        target.setStatus(status);
        return status;
    }

    public record ReportRow(long id, LocalDateTime stamp, String site, String destination, String phase) {}
    public enum ReportKind { REQUESTS, DONATIONS, TRANSFERS }

    public Map<String,Object> reports(User actor, ReportKind kind, Long siteId, String region,
                                      LocalDate from, LocalDate to, int page) {
        require(actor, Role.ROLE_SUPER_ADMIN);
        if (page < 0 || (from != null && to != null && from.isAfter(to))
                || (to != null && to.getYear() > 9999))
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST);
        var sites = hospitals.operationalHospitals();
        var result = new HashMap<String,Object>();
        result.put("sites", sites);
        result.put("regions", sites.stream().map(Hospital::getRegion).filter(Objects::nonNull)
                .filter(v -> !v.isBlank()).distinct().sorted().toList());
        result.put("kind", kind.name());
        result.put("siteId", siteId);
        result.put("region", region);
        result.put("from", from);
        result.put("to", to);
        result.put("page", page);
        var params = new HashMap<String,Object>();
        boolean transfer = kind == ReportKind.TRANSFERS;
        String table = switch (kind) {
            case REQUESTS -> "blood_requests";
            case DONATIONS -> "blood_donations";
            case TRANSFERS -> "hospital_transfers";
        };
        String date = transfer ? "x.created_at" : "x.requested_at";
        String source = " FROM " + table + " x WHERE 1=1";
        String origin = transfer ? "x.sender_id" : "x.hospital_id";
        if (siteId != null || (region != null && !region.isBlank())) {
            var ids = sites.stream().filter(h -> siteId == null || siteId.equals(h.getId()))
                    .filter(h -> region == null || region.isBlank() || region.equals(h.getRegion()))
                    .map(Hospital::getId).toList();
            params.put("ids", ids);
            source += ids.isEmpty() ? " AND 1=0" : transfer ?
                    " AND (x.sender_id IN (:ids) OR x.receiver_id IN (:ids))" : " AND x.hospital_id IN (:ids)";
        }
        if (from != null) {
            source += " AND " + date + " >= :start";
            params.put("start", from.atStartOfDay());
        }
        if (to != null) {
            source += " AND " + date + " <= :end";
            params.put("end", to.atTime(23,59,59,999999000));
        }
        long total = db.queryForObject("SELECT COUNT(*)" + source, params, Long.class);
        params.put("offset", 25L * page);
        var names = new HashMap<Long,String>();
        sites.forEach(h -> names.put(h.getId(), h.getName()));
        String fields = transfer ? "x.receiver_id, x.state" : "NULL, x.status";
        result.put("rows", db.query("SELECT x.id, " + date + ", " + origin + ", "
                + fields + source + " ORDER BY " + date + " DESC, x.id DESC LIMIT 25 OFFSET :offset",
                params, (rs, i) -> new ReportRow(rs.getLong(1), rs.getTimestamp(2).toLocalDateTime(),
                    names.get(rs.getLong(3)), transfer ? names.get(rs.getLong(4)) : null, rs.getString(5))));
        result.put("total", total);
        result.put("more", total > (page + 1L) * 25);
        return result;
    }

    public record Day(LocalDate date, long requests, long donations, long completed, long checked) {}
    public record Stock(String type, int available, int reserved, int threshold) {
        public boolean alert() { return available == 0 || available < threshold; }
    }

    static void require(User actor, Role role) {
        if (actor == null || actor.getStatus() != UserStatus.ACTIVE || actor.getRole() != role
                || (role == Role.ROLE_HOSPITAL_ADMIN && actor.getHospitalId() == null))
            throw new AccessDeniedException("Invalid administrative scope");
    }

    public Map<String,Object> hospital(User actor, int days, LocalDate from, LocalDate to) {
        require(actor, Role.ROLE_HOSPITAL_ADMIN);
        long id = actor.getHospitalId();
        var params = new HashMap<String,Object>();
        params.put("ids", List.of(id));
        params.put("actor", actor.getId());
        var result = activity(params,days,from,to);
        var stock = db.query("""
            SELECT blood_type, units_available, units_reserved, low_stock_threshold
            FROM blood_inventory WHERE hospital_id IN (:ids) ORDER BY blood_type
            """, params, (rs,i) -> new Stock(BloodType.valueOf(rs.getString(1)).getDisplayName(),
                rs.getInt(2),rs.getInt(3),rs.getInt(4)));
        result.put("stock",stock);
        result.put("missingTypes", BloodType.values().length - stock.size());
        params.put("now",result.get("now"));
        result.put("urgent", db.queryForList("""
            SELECT CASE WHEN state='PUBLISHED' AND expires_at<=:now THEN 'EXPIRED' ELSE state END AS phase,
                   COUNT(*) AS total FROM urgent_needs WHERE hospital_id IN (:ids) GROUP BY phase
            """,params));
        result.put("stockMax",stock.stream().mapToInt(s -> Math.max(s.available(),s.reserved())).max().orElse(0)+1L);
        result.put("alerts",stock.stream().filter(Stock::alert).count());
        result.put("inbox", count("notifications WHERE recipient_id=:actor AND read_at IS NULL",params));
        result.put("checks",count("blood_donations WHERE hospital_id IN (:ids) AND status='COMPLETED' AND check_result='AWAITING'",params));
        result.put("waiting",count("blood_donations WHERE hospital_id IN (:ids) AND status IN ('ALTERNATIVE_PROPOSED','INFORMATION_REQUESTED')",params));
        result.put("cancelCount",count("blood_requests WHERE hospital_id IN (:ids) AND cancellation_requested AND status IN ('PENDING','INFORMATION_REQUESTED','APPROVED')",params));
        result.put("review",db.queryForList("""
            SELECT id, blood_type, quantity, urgency, needed_date, cancellation_requested
            FROM blood_requests WHERE hospital_id IN (:ids) AND (status='PENDING' OR
            (cancellation_requested AND status IN ('INFORMATION_REQUESTED','APPROVED')))
            ORDER BY CASE urgency WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 ELSE 2 END,
            needed_date IS NULL, needed_date, requested_at, id LIMIT 6
            """,params).stream().map(row -> {
            row.put("blood_type", BloodType.valueOf((String) row.get("blood_type")).getDisplayName());
            return row;
        }).toList());
        String today = "blood_donations WHERE hospital_id IN (:ids) AND status='APPROVED' AND preferred_date=:today";
        result.put("appointments",count(today,params));
        result.put("schedule",db.queryForList("SELECT id, preferred_time FROM "+today+
                " ORDER BY preferred_time IS NULL, preferred_time, id LIMIT 6",params));
        result.put("events",db.queryForList("""
            SELECT 'requests' AS kind, r.id AS ref, e.created_at AS stamp, e.action AS operation
            FROM request_events e JOIN blood_requests r ON e.request_id=r.id WHERE r.hospital_id IN (:ids)
            UNION ALL SELECT 'donations', d.id, e.created_at, e.action
            FROM donation_events e JOIN blood_donations d ON e.donation_id=d.id WHERE d.hospital_id IN (:ids)
            UNION ALL SELECT 'inventory', id, created_at, blood_type FROM inventory_adjustments WHERE hospital_id IN (:ids)
            ORDER BY stamp DESC, ref DESC LIMIT 10
            """,params));
        return result;
    }

    public List<Map<String,Object>> history(User actor, Long before) {
        require(actor, Role.ROLE_SUPER_ADMIN);
        return db.queryForList("""
                SELECT id, actor_id, operation, target_id, reason, created_at FROM admin_activity
                WHERE id < :before ORDER BY id DESC LIMIT 51
                """, Map.of("before", before == null ? Long.MAX_VALUE : before));
    }

    public Map<String,Object> network(User actor, int days, Long hospitalId, String region, LocalDate from, LocalDate to) {
        require(actor,Role.ROLE_SUPER_ADMIN);
        var all = hospitals.operationalHospitals();
        var scoped = all.stream().filter(h -> hospitalId == null || hospitalId.equals(h.getId()))
                .filter(h -> region == null || region.isBlank() || region.equals(h.getRegion())).toList();
        var params = new HashMap<String,Object>();
        params.put("ids",scoped.isEmpty()?List.of(-1L):scoped.stream().map(Hospital::getId).toList());
        var result = activity(params,days,from,to);
        result.put("sites",all);
        result.put("regions",all.stream().map(Hospital::getRegion).filter(Objects::nonNull).distinct().sorted().toList());
        result.put("siteId",hospitalId);
        result.put("region",region);
        result.put("siteCount",scoped.size());
        for (HospitalStatus s : HospitalStatus.values())
            result.put(s.name(),scoped.stream().filter(h->h.getStatus()==s).count());
        result.put("usersCount",count("users WHERE role_id='ROLE_USER'",params));
        result.put("failed",count("notifications WHERE delivery_state='FAILED'",params)
                +count("account_mail_outbox WHERE delivery_state='FAILED'",params));
        result.put("alerts",count("blood_inventory WHERE hospital_id IN (:ids) AND (units_available=0 OR units_available<low_stock_threshold)",params));
        result.put("work",db.queryForList("""
            SELECT h.name, h.id, h.status,
            (SELECT COUNT(*) FROM blood_requests r WHERE r.hospital_id=h.id AND r.status='PENDING') AS req,
            (SELECT COUNT(*) FROM blood_donations d WHERE d.hospital_id=h.id AND d.status='PENDING') AS don,
            (SELECT COUNT(*) FROM blood_requests r WHERE r.hospital_id=h.id AND r.status='PENDING'
             AND r.needed_date<:today) +
            (SELECT COUNT(*) FROM blood_donations d WHERE d.hospital_id=h.id AND d.status='PENDING'
             AND d.preferred_date<:today) AS overdue,
            (SELECT COUNT(*) FROM blood_inventory b WHERE b.hospital_id=h.id
             AND (b.units_available=0 OR b.units_available<b.low_stock_threshold)) AS low_count
            FROM hospitals h WHERE h.id IN (:ids) ORDER BY req DESC, don DESC, h.name
            """,params));
        result.put("adminActivity",db.queryForList("""
            SELECT actor_id, operation, target_id, reason, created_at FROM admin_activity
            ORDER BY id DESC LIMIT 10
            """,params));
        result.put("events",db.queryForList("""
            SELECT 'inventory-adjustments' AS kind, a.id AS ref, a.created_at AS stamp,
                   CONCAT(h.name,' · ',a.previous_units,' → ',a.new_units) AS operation
            FROM inventory_adjustments a JOIN hospitals h ON h.id=a.hospital_id WHERE h.id IN (:ids)
            UNION ALL SELECT 'hospitals', h.id, h.updated_at, CONCAT(h.name,' · ',h.status)
            FROM hospitals h WHERE h.id IN (:ids) ORDER BY stamp DESC, ref DESC LIMIT 10
            """,params));
        return result;
    }

    private long count(String source, Map<String,Object> params) {
        return db.queryForObject("SELECT COUNT(*) FROM "+source,params,Long.class);
    }

    private Map<LocalDate,Long> series(String table, String field, Map<String,Object> params) {
        String sql="SELECT DATE("+field+"), COUNT(*) FROM "+table+
                " WHERE hospital_id IN (:ids) AND "+field+">=:start AND "+field+"<:end GROUP BY DATE("+field+")";
        return db.query(sql,params,rs -> {
            Map<LocalDate,Long> rows = new HashMap<>();
            while(rs.next()) rows.put(rs.getDate(1).toLocalDate(),rs.getLong(2));
            return rows;
        });
    }

    private Map<String,Object> activity(Map<String,Object> params,int range,LocalDate from,LocalDate to) {
        var result = new HashMap<String,Object>();
        var now=LocalDateTime.now(MYANMAR);
        LocalDate today=now.toLocalDate(), end=today.plusDays(1), start=end.minusDays(range==30?30:range==1?1:7);
        if (from != null || to != null) {
            if (from == null || to == null || from.isAfter(to) || to.isAfter(today)
                    || java.time.temporal.ChronoUnit.DAYS.between(from,to) >= 366) {
                result.put("dateError", true);
            } else {
                start = from;
                end = to.plusDays(1);
                result.put("from",from);
                result.put("to",to);
            }
        }
        result.put("lastDay",end.minusDays(1));
        params.put("today",today);
        params.put("start",start.atStartOfDay());
        params.put("end",end.atStartOfDay());
        var requests=series("blood_requests","requested_at",params);
        var donations=series("blood_donations","requested_at",params);
        var completed=series("blood_donations","completed_at",params);
        var checked=series("blood_donations","checked_at",params);
        var days=start.datesUntil(end).map(d->new Day(d,requests.getOrDefault(d,0L),donations.getOrDefault(d,0L),
                completed.getOrDefault(d,0L),checked.getOrDefault(d,0L))).toList();
        long max=days.stream().mapToLong(d->Math.max(d.requests(),d.donations())).max().orElse(0);
        result.put("days",days);
        result.put("peak",Math.max(1,max));
        result.put("today",today);
        result.put("now",now);
        result.put("stamp",now.format(DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm",Locale.ENGLISH)));
        result.put("requestsTotal",days.stream().mapToLong(Day::requests).sum());
        result.put("donationsTotal",days.stream().mapToLong(Day::donations).sum());
        result.put("requestCount",count("blood_requests WHERE hospital_id IN (:ids) AND status='PENDING'",params));
        result.put("donationCount",count("blood_donations WHERE hospital_id IN (:ids) AND status='PENDING'",params));
        result.put("requestWaiting",count("blood_requests WHERE hospital_id IN (:ids) AND status='INFORMATION_REQUESTED'",params));
        return result;
    }
}
