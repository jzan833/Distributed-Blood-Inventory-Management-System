package com.redhope.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.enums.HospitalStatus;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import com.redhope.repository.BloodInventoryRepository;
import com.redhope.entity.BloodInventory;

@Service
public class HospitalService {

    private static final Logger logger = LoggerFactory.getLogger(HospitalService.class);

    private final HospitalRepository hospitalRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AccountMailService accountMail;
    private final BloodInventoryRepository inventory;

    public HospitalService(HospitalRepository hospitalRepository,
                           UserRepository userRepository,
                           PasswordEncoder passwordEncoder, AccountMailService accountMail, BloodInventoryRepository inventory) {
        this.hospitalRepository = hospitalRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.accountMail = accountMail;
        this.inventory = inventory;
    }

    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired
    public HospitalService(HospitalRepository hospitals, UserRepository users, PasswordEncoder encoder,
                           AccountMailService mail, BloodInventoryRepository inventory,
                           org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this(hospitals, users, encoder, mail, inventory);
        this.jdbc = jdbc;
    }

    public record Listing(String nameMy, String cityMy, String addressMy, String region, String regionMy,
                          String township, String townshipMy, String photoData, boolean publish) {}

    @Transactional
    public Hospital registerHospital(String name, String city, String address, String email, String phone,
                                     String username, String adminEmail, String password, User actor, Listing listing) {
        if (actor == null || actor.getRole() != Role.ROLE_SUPER_ADMIN || actor.getStatus() != UserStatus.ACTIVE)
            throw new AccessDeniedException("Active super admin required.");
        byte[] photo = HospitalPhoto.decode(listing.photoData());
        if (listing.publish()) {
            for (String value : new String[]{listing.cityMy(), listing.region(), listing.regionMy(),
                    listing.township(), listing.townshipMy()}) {
                if (value == null || value.isBlank() || value.length() > 100)
                    throw new IllegalArgumentException("Complete the bilingual location before publishing.");
            }
            if (listing.nameMy() == null || listing.nameMy().isBlank() || listing.nameMy().length() > 255
                    || listing.addressMy() == null || listing.addressMy().isBlank() || listing.addressMy().length() > 500
                    || !phone.matches("[+0-9() .-]{3,30}"))
                throw new IllegalArgumentException("Check the public name, address and phone.");
        }
        var hospital = createHospital(name, city, address, email, phone, username, adminEmail, password, actor);
        AdminActivity.record(jdbc, actor.getId(), "HOSPITAL_CREATED", hospital.getId(), "Verified hospital onboarding");
        if (photo != null) jdbc.update("INSERT INTO hospital_photos(hospital_id,photo) VALUES (?,?)", hospital.getId(), photo);
        if (listing.publish()) {
            hospital.setRegion(listing.region());
            hospital.setTownship(listing.township());
            jdbc.update("""
                    INSERT INTO public_facilities (name,city,address,phone,region,township,
                        name_my,city_my,address_my,region_my,township_my,verification_method,verification_note,
                        verified_by,verified_at,partner_hospital_id,partner_confirmation_note,partner_confirmed_by,
                        partner_confirmed_at,created_by,updated_by,created_at,updated_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,'DIRECT_FACILITY','Confirmed by registering administrator',
                        ?,NOW(),?,'Participation confirmed during registration',?,NOW(),?,?,NOW(),NOW())
                    """, name, city, address, phone, listing.region(), listing.township(), listing.nameMy(),
                    listing.cityMy(), listing.addressMy(), listing.regionMy(), listing.townshipMy(),
                    actor.getId(), hospital.getId(), actor.getId(), actor.getId(), actor.getId());
            AdminActivity.record(jdbc, actor.getId(), "HOSPITAL_PUBLISHED", hospital.getId(), "Direct confirmation during onboarding");
        }
        return hospital;
    }

    public List<Hospital> getAllHospitals() {
        return hospitalRepository.operationalHospitals();
    }

    public Hospital getHospitalById(Long id) {
        return hospitalRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Hospital not found with id: " + id));
    }

    @Transactional
    public Hospital createHospital(String name, String city, String address, String contactEmail, String contactPhone,
                                    String adminUsername, String adminEmail, String tempPassword,
                                    User actor) {
        if (actor == null || actor.getRole() != Role.ROLE_SUPER_ADMIN || actor.getStatus() != UserStatus.ACTIVE) {
            throw new AccessDeniedException("Only an active super admin can create hospitals.");
        }
        if (adminEmail == null || adminEmail.isBlank() || adminEmail.length() > 255 || !adminEmail.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new IllegalArgumentException("A valid admin email is required.");
        }
        adminEmail = adminEmail.trim();
        if (tempPassword != null && !tempPassword.isBlank()) {
            throw new IllegalArgumentException("Temporary passwords are not supported; an email setup link is required.");
        }
        if (hospitalRepository.findByNameAndCity(name, city).isPresent()) {
            throw new IllegalArgumentException("A hospital with this name already exists in " + city);
        }

        Hospital hospital = new Hospital();
        hospital.setName(name);
        hospital.setCity(city);
        hospital.setAddress(address);
        hospital.setContactEmail(contactEmail);
        hospital.setContactPhone(contactPhone);
        hospital.setStatus(HospitalStatus.ACTIVE);
        hospital = hospitalRepository.save(hospital);
        for (BloodType type : BloodType.values()) {
            BloodInventory row = new BloodInventory();
            row.setHospital(hospital); row.setBloodType(type);
            inventory.save(row);
        }

        assignAdmin(hospital, adminUsername, adminEmail, contactPhone, city);
        logger.info("Hospital created: id={}, name={}, city={}", hospital.getId(), hospital.getName(), hospital.getCity());
        return hospital;
    }

    private void assignAdmin(Hospital hospital, String adminUsername, String adminEmail, String contactPhone, String city) {
        if (adminEmail != null && !adminEmail.trim().isEmpty()) {
            if (userRepository.existsByEmail(adminEmail)) {
                throw new IllegalArgumentException("Email " + adminEmail + " is already registered.");
            }

            User admin = new User();
            admin.setFullName(adminUsername != null && !adminUsername.trim().isEmpty() ? adminUsername : "Hospital Admin");
            admin.setEmail(adminEmail);
            admin.setPassword(passwordEncoder.encode(java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID()));
            admin.setPhone(contactPhone);
            admin.setBloodType(BloodType.O_POSITIVE);
            admin.setCity(city);
            admin.setRole(Role.ROLE_HOSPITAL_ADMIN);
            admin.setStatus(UserStatus.ACTIVE);
            admin.setHospitalId(hospital.getId());
            admin = userRepository.save(admin);
            accountMail.sendPasswordLink(admin.getId(), admin.getEmail(), AccountActionTokenService.Purpose.PASSWORD_SETUP);
        }

    }

    @Transactional
    public void connectPending(long id, String email, String reference, User actor) {
        OperationsService.require(actor, Role.ROLE_SUPER_ADMIN);
        if (reference == null || reference.isBlank() || reference.length() > 200 ||
                email == null || email.length() > 255 || !email.matches("^[^\\s@]+@[^\\s@]+[.][^\\s@]+$"))
            throw new IllegalArgumentException("Check the email and direct confirmation reference.");
        Hospital hospital = hospitalRepository.findLockedById(id).orElseThrow(
                () -> new IllegalArgumentException("Unknown hospital."));
        if (hospital.getStatus() != HospitalStatus.PENDING || !getHospitalAdmins(id).isEmpty())
            throw new IllegalArgumentException("This hospital is already assigned or unavailable.");
        int changed = jdbc.update("""
                UPDATE public_facilities f JOIN hospitals h ON h.directory_facility_id=f.id
                SET f.partner_hospital_id=h.id, f.partner_confirmation_note=?, f.partner_confirmed_by=?,
                    f.partner_confirmed_at=NOW(), f.updated_by=?, f.updated_at=NOW()
                WHERE h.id=? AND f.directory_state='PUBLISHED' AND f.partner_hospital_id IS NULL
                """,reference.trim(),actor.getId(),actor.getId(),id);
        if (changed != 1) throw new IllegalArgumentException("Check the published directory entry first.");
        for (BloodType type : BloodType.values()) {
            if (inventory.findByHospitalAndBloodType(hospital,type).isPresent()) continue;
            BloodInventory row = new BloodInventory();
            row.setHospital(hospital);
            row.setBloodType(type);
            inventory.save(row);
        }
        AdminActivity.record(jdbc, actor.getId(), "HOSPITAL_CONNECTED", id, reference);
        assignAdmin(hospital,null,email.trim(),hospital.getContactPhone(),hospital.getCity());
        hospital.setStatus(HospitalStatus.ACTIVE);
    }

    @Transactional
    public Hospital updateHospital(Long hospitalId, String name, String city, String address,
                                    String contactEmail, String contactPhone,
                                    User actor) {
        if (actor == null || actor.getRole() != Role.ROLE_SUPER_ADMIN || actor.getStatus() != UserStatus.ACTIVE) {
            throw new AccessDeniedException("Only an active super admin can edit hospital profiles.");
        }
        Hospital hospital = getHospitalById(hospitalId);

        if (name != null && !name.trim().isEmpty()) {
            hospital.setName(name.trim());
        }
        if (city != null && !city.trim().isEmpty()) {
            hospital.setCity(city.trim());
        }
        if (address != null && !address.trim().isEmpty()) {
            hospital.setAddress(address.trim());
        }
        if (contactEmail != null && !contactEmail.trim().isEmpty()) {
            hospital.setContactEmail(contactEmail.trim());
        }
        if (contactPhone != null && !contactPhone.trim().isEmpty()) {
            hospital.setContactPhone(contactPhone.trim());
        }

        hospital = hospitalRepository.save(hospital);

        logger.info("Hospital updated: id={}, name={}", hospital.getId(), hospital.getName());
        return hospital;
    }

    @Transactional
    public void updateProfile(Long id, String name, String city, String address, String email,
                              String phone, User actor, String photoData) {
        Hospital hospital = updateHospital(id, name, city, address, email, phone, actor);
        byte[] photo = HospitalPhoto.decode(photoData);
        if (photo != null) {
            jdbc.update("""
                    INSERT INTO hospital_photos(hospital_id,photo) VALUES (?,?)
                    ON DUPLICATE KEY UPDATE photo=?
                    """,hospital.getId(),photo,photo);
        }
    }

    @Transactional
    public Hospital toggleHospitalStatus(Long id, User actor, String reason) {
        Hospital hospital = toggleHospitalStatus(id, actor);
        AdminActivity.record(jdbc, actor.getId(), "HOSPITAL_" + hospital.getStatus(), id, reason);
        return hospital;
    }

    @Transactional
    public void updateProfile(Long id, String name, String city, String address, String email,
                              String phone, User actor, String photoData, String reason) {
        updateProfile(id, name, city, address, email, phone, actor, photoData);
        AdminActivity.record(jdbc, actor.getId(), "HOSPITAL_EDITED", id, reason);
    }

    @Transactional
    public Hospital toggleHospitalStatus(Long hospitalId, User actor) {
        if (actor == null || actor.getRole() != Role.ROLE_SUPER_ADMIN || actor.getStatus() != UserStatus.ACTIVE) {
            throw new AccessDeniedException("Only an active super admin can change hospital status.");
        }
        Hospital hospital = hospitalRepository.findLockedById(hospitalId)
                .orElseThrow(() -> new IllegalArgumentException("Hospital not found with id: " + hospitalId));

        if (hospital.getStatus() == HospitalStatus.ACTIVE) {
            hospital.setStatus(HospitalStatus.SUSPENDED);
        } else if (hospital.getStatus() == HospitalStatus.SUSPENDED) {
            hospital.setStatus(HospitalStatus.ACTIVE);
        } else {
            throw new IllegalArgumentException("Only ACTIVE and SUSPENDED hospitals can be toggled.");
        }

        hospital = hospitalRepository.save(hospital);

        logger.info("Hospital status toggled: id={}, newStatus={}", hospital.getId(), hospital.getStatus());
        return hospital;
    }

    public List<User> getHospitalAdmins(Long hospitalId) {
        return userRepository.findByHospitalIdAndRole(hospitalId, Role.ROLE_HOSPITAL_ADMIN);
    }

    public Map<Long, String> getHospitalAdminNames(List<Hospital> hospitals) {
        return hospitals.stream()
                .collect(Collectors.toMap(
                        Hospital::getId,
                        h -> {
                            List<User> admins = userRepository.findByHospitalIdAndRole(h.getId(), Role.ROLE_HOSPITAL_ADMIN);
                            return admins.isEmpty() ? "Unassigned" : admins.get(0).getFullName();
                        }
                ));
    }

    public Map<Long, String> getHospitalAdminEmails(List<Hospital> hospitals) {
        return hospitals.stream()
                .collect(Collectors.toMap(
                        Hospital::getId,
                        h -> {
                            List<User> admins = userRepository.findByHospitalIdAndRole(h.getId(), Role.ROLE_HOSPITAL_ADMIN);
                            return admins.isEmpty() ? "N/A" : admins.get(0).getEmail();
                        }
                ));
    }
}
