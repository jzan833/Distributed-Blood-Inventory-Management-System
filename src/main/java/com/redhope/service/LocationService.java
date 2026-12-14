package com.redhope.service;

import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** T11 directory/location foundation only. Legacy city is never guessed to mean region/township. */
@Service
@Transactional
public class LocationService {
    public record Facility(long id,String name,String region,String township,String address,String phone) {}
    private final UserRepository users;
    private final HospitalRepository hospitals;
    private final JdbcTemplate jdbc;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;
    public LocationService(UserRepository users,HospitalRepository hospitals,JdbcTemplate jdbc) { this.users=users;this.hospitals=hospitals;this.jdbc=jdbc; }
    private User account(User actor,Role role) {
        if(actor==null || actor.getId()==null) throw new AccessDeniedException("Sign in first.");
        User current=users.findLockedById(actor.getId()).orElseThrow(()->new AccessDeniedException("Account unavailable."));
        if(entityManager!=null) entityManager.refresh(current,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(current.getRole()!=role || current.getStatus()!=UserStatus.ACTIVE) throw new AccessDeniedException("Account role is not permitted.");
        return current;
    }
    public void donor(User actor,String bloodType,String region,String township) {
        profile(actor,bloodType,region,township,null,null,null);
    }

    private String contact(String value, int max) {
        if (value.isBlank() || value.strip().length() > max)
            throw new IllegalArgumentException("Enter a valid name, phone and city.");
        return value.strip();
    }

    public void profile(User actor, String bloodType, String region, String township,
                        String fullName, String phone, String city) {
        User u=account(actor,Role.ROLE_USER);
        if (fullName != null) u.setFullName(contact(fullName,100));
        if (phone != null) u.setPhone(contact(phone,20));
        if (city != null) u.setCity(contact(city,100));
        u.setBloodType(bloodType==null || bloodType.isBlank()?null:BloodType.valueOf(bloodType));
        u.setRegion(optional(region));u.setTownship(optional(township));
        if(u.getTownship()!=null && u.getRegion()==null) throw new IllegalArgumentException("Choose a region with your township.");
        users.saveAndFlush(u);
    }
    public record SavedFacility(long id, String name, String myanmarName) {}

    @Transactional(readOnly=true)
    public List<SavedFacility> saved(User actor) {
        if (actor == null || actor.getId() == null || actor.getRole() != Role.ROLE_USER
                || actor.getStatus() != UserStatus.ACTIVE) throw new AccessDeniedException("Active user required.");
        return jdbc.query("""
                SELECT f.id, f.name, COALESCE(NULLIF(f.name_my,''), f.name)
                FROM saved_facilities s JOIN public_facilities f ON f.id=s.facility_id
                WHERE s.user_id=? AND
                """ + HospitalRepository.PUBLISHED + " ORDER BY f.name, f.id",
                (rs,n) -> new SavedFacility(rs.getLong(1),rs.getString(2),rs.getString(3)), actor.getId());
    }

    public void saveFacility(User actor, long id, boolean save) {
        User owner = account(actor, Role.ROLE_USER);
        if (!save) {
            jdbc.update("DELETE FROM saved_facilities WHERE user_id=? AND facility_id=?",owner.getId(),id);
            return;
        }
        jdbc.update("""
                INSERT INTO saved_facilities (user_id,facility_id)
                SELECT ?, f.id FROM public_facilities f WHERE f.id=? AND
                """ + HospitalRepository.PUBLISHED + " ON DUPLICATE KEY UPDATE facility_id=facility_id",
                owner.getId(),id);
    }

    public void hospital(User actor,long id,String region,String township) {
        // Hospital first is consistent with publication/suspension; actor verification cannot change ownership.
        Hospital h=hospitals.findLockedById(id).orElseThrow(()->new IllegalArgumentException("Hospital not found."));
        if(entityManager!=null) entityManager.refresh(h,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        account(actor,Role.ROLE_SUPER_ADMIN);
        h.setRegion(UrgentNeedService.required(region,100));h.setTownship(UrgentNeedService.required(township,100));
        hospitals.saveAndFlush(h);
        AdminActivity.record(jdbc, actor.getId(), "HOSPITAL_LOCATION", id, "Region and township update");
    }
    static String optional(String text) {
        if(text==null || text.isBlank()) return null;
        if(text.trim().length()>100) throw new IllegalArgumentException("Location must be at most 100 characters.");
        return text.trim();
    }
    @Transactional(readOnly=true)
    public List<Facility> search(String region,String township) {
        region=optional(region);township=optional(township);
        return jdbc.query("SELECT id,name,region,township,address,contact_phone FROM hospitals WHERE status='ACTIVE' AND (? IS NULL OR LOWER(TRIM(region))=LOWER(?)) AND (? IS NULL OR LOWER(TRIM(township))=LOWER(?)) ORDER BY name LIMIT 100",
                (rs,n)->new Facility(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6)),region,region,township,township);
    }
}
