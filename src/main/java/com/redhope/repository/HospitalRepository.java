package com.redhope.repository;

import com.redhope.entity.Hospital;
import com.redhope.enums.HospitalStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface HospitalRepository extends JpaRepository<Hospital, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM Hospital h WHERE h.id = :id")
    Optional<Hospital> findLockedById(@org.springframework.data.repository.query.Param("id") Long id);

    String PUBLISHED = """
            f.directory_state = 'PUBLISHED'
            AND LOWER(CONCAT_WS(' ', f.name, f.city, f.region, f.township, f.address, f.verification_note))
                NOT REGEXP '(^|[^a-z0-9])(synthetic|fixture|t[0-9]{2})([^a-z0-9]|$)'
            """;

    String DESTINATIONS = """
            FROM public_facilities f JOIN hospitals h ON
              (f.partner_hospital_id = h.id AND h.status = 'ACTIVE')
              OR (f.partner_hospital_id IS NULL AND h.directory_facility_id = f.id AND h.status = 'PENDING')
            WHERE """ + " " + PUBLISHED;

    interface Destination {
        Long getId();
        String getName();
        String getCity();
        String getAddress();
        String getPhone();
        String getStatus();
    }

    @Query(value = """
            SELECT h.id, f.name, COALESCE(NULLIF(f.city,''), f.township) AS city,
                   f.address, f.phone, h.status
            """ + DESTINATIONS + " ORDER BY f.name, f.township", nativeQuery = true)
    List<Destination> applicationDestinations();

    @Query(value = "SELECT h.* " + DESTINATIONS + " AND h.id = :id FOR UPDATE", nativeQuery = true)
    Optional<Hospital> lockDestination(@org.springframework.data.repository.query.Param("id") Long id);

    @Query("SELECT h FROM Hospital h ORDER BY h.name, h.id")
    List<Hospital> operationalHospitals();

    List<Hospital> findByStatusOrderByNameAsc(HospitalStatus status);

    Optional<Hospital> findByNameAndCity(String name, String city);

    List<Hospital> findByCityAndStatus(String city, HospitalStatus status);

    @Query("SELECT h FROM Hospital h ORDER BY h.createdAt DESC")
    List<Hospital> findAllByOrderByCreatedAtDesc(org.springframework.data.domain.Pageable pageable);
}
