package com.redhope.repository;

import com.redhope.entity.BloodInventory;
import com.redhope.entity.Hospital;
import com.redhope.enums.BloodType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BloodInventoryRepository extends JpaRepository<BloodInventory, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM BloodInventory i WHERE i.hospital = :hospital AND i.bloodType = :bloodType")
    Optional<BloodInventory> findLockedStock(@Param("hospital") Hospital hospital, @Param("bloodType") BloodType bloodType);

    Optional<BloodInventory> findByHospitalAndBloodType(Hospital hospital, BloodType bloodType);

    List<BloodInventory> findByHospitalOrderByBloodTypeAsc(Hospital hospital);

    List<BloodInventory> findByHospitalAndUnitsAvailableLessThanOrderByUnitsAvailableAsc(Hospital hospital, int threshold);

    long countByHospitalAndUnitsAvailableLessThan(Hospital hospital, int threshold);

    @Modifying
    @Query("UPDATE BloodInventory bi SET bi.unitsAvailable = bi.unitsAvailable + :delta, " +
           "bi.lastUpdated = CURRENT_TIMESTAMP, bi.confirmedAt = NULL, bi.updatedAt = CURRENT_TIMESTAMP, bi.version = bi.version + 1 " +
           "WHERE bi.hospital = :hospital AND bi.bloodType = :bloodType AND bi.unitsAvailable + :delta >= 0")
    int adjustStock(@Param("hospital") Hospital hospital, @Param("bloodType") BloodType bloodType, @Param("delta") int delta);
}
