package com.redhope.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.redhope.entity.BloodInventory;
import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.entity.InventoryAdjustment;
import com.redhope.enums.BloodType;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.enums.HospitalStatus;
import com.redhope.repository.BloodInventoryRepository;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.InventoryAdjustmentRepository;

@Service
@Transactional
public class InventoryService {

    private static final Logger logger = LoggerFactory.getLogger(InventoryService.class);

    private final BloodInventoryRepository bloodInventoryRepository;
    private final HospitalRepository hospitalRepository;
    private final InventoryAdjustmentRepository adjustments;

    public InventoryService(BloodInventoryRepository bloodInventoryRepository,
                            HospitalRepository hospitalRepository, InventoryAdjustmentRepository adjustments) {
        this.bloodInventoryRepository = bloodInventoryRepository;
        this.hospitalRepository = hospitalRepository;
        this.adjustments = adjustments;
    }

    @Transactional(readOnly = true)
    public List<BloodInventory> getInventoryForHospital(Hospital hospital) {
        List<BloodInventory> inventory = bloodInventoryRepository.findByHospitalOrderByBloodTypeAsc(hospital);
        Map<BloodType, BloodInventory> rows = inventory.stream().collect(Collectors.toMap(BloodInventory::getBloodType, bi -> bi));
        return java.util.Arrays.stream(BloodType.values()).map(type -> rows.computeIfAbsent(type, ignored -> {
            BloodInventory row = new BloodInventory(); row.setHospital(hospital); row.setBloodType(type); return row;
        })).toList();
    }

    public BloodInventory updateStock(Hospital hospital, BloodType bloodType, int newUnits, int threshold, long expectedVersion, String reason, User admin) {
        requireOwner(hospital, admin);
        requireBloodType(bloodType);
        if (newUnits < 0 || threshold < 0) {
            throw new IllegalArgumentException("Stock and threshold cannot be negative.");
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new IllegalArgumentException("A reason of up to 500 characters is required.");
        }
        Hospital locked = hospitalRepository.findLockedById(hospital.getId())
                .orElseThrow(() -> new IllegalArgumentException("Hospital not found."));
        requireOwner(locked, admin);

        BloodInventory inventory = bloodInventoryRepository
                .findByHospitalAndBloodType(locked, bloodType)
                .orElseGet(() -> createInventoryRow(locked, bloodType));

        if (inventory.getVersion() == null || inventory.getVersion() != expectedVersion) {
            throw new IllegalArgumentException("Stock has changed. Reload the page and try again.");
        }

        int oldUnits = inventory.getUnitsAvailable();
        inventory.setUnitsAvailable(newUnits);
        inventory.setLowStockThreshold(threshold);
        inventory.setConfirmedAt(LocalDateTime.now());
        BloodInventory saved = bloodInventoryRepository.saveAndFlush(inventory);
        InventoryAdjustment adjustment = new InventoryAdjustment();
        adjustment.setHospital(locked); adjustment.setActor(admin); adjustment.setBloodType(bloodType);
        adjustment.setPreviousUnits(oldUnits); adjustment.setNewUnits(newUnits); adjustment.setReason(reason.trim());
        adjustments.save(adjustment);

        logger.info("Inventory updated for hospital={}, bloodType={}, oldUnits={}, newUnits={}",
                hospital.getName(), bloodType, oldUnits, newUnits);

        return saved;
    }

    public BloodInventory updateThreshold(Hospital hospital, BloodType bloodType, int newThreshold, User admin) {
        requireOwner(hospital, admin);
        requireBloodType(bloodType);
        if (newThreshold < 0) {
            throw new IllegalArgumentException("Low stock threshold cannot be negative.");
        }

        Hospital locked = hospitalRepository.findLockedById(hospital.getId())
                .orElseThrow(() -> new IllegalArgumentException("Hospital not found."));
        requireOwner(locked, admin);
        BloodInventory inventory = bloodInventoryRepository
                .findByHospitalAndBloodType(locked, bloodType)
                .orElseGet(() -> createInventoryRow(locked, bloodType));

        int oldThreshold = inventory.getLowStockThreshold();
        inventory.setLowStockThreshold(newThreshold);
        BloodInventory saved = bloodInventoryRepository.saveAndFlush(inventory);

        logger.info("Threshold updated for hospital={}, bloodType={}, oldThreshold={}, newThreshold={}",
                hospital.getName(), bloodType, oldThreshold, newThreshold);

        return saved;
    }

    private void requireBloodType(BloodType bloodType) {
        if (bloodType == null) {
            throw new IllegalArgumentException("A blood type is required.");
        }
    }

    private void requireOwner(Hospital hospital, User admin) {
        if (hospital == null || admin == null || admin.getRole() != Role.ROLE_HOSPITAL_ADMIN ||
                admin.getStatus() != UserStatus.ACTIVE || hospital.getStatus() != HospitalStatus.ACTIVE ||
                hospital.getId() == null || !hospital.getId().equals(admin.getHospitalId())) {
            throw new IllegalArgumentException("Inventory does not belong to your hospital.");
        }
    }

    private BloodInventory createInventoryRow(Hospital hospital, BloodType bloodType) {
        BloodInventory inventory = new BloodInventory();
        inventory.setHospital(hospital);
        inventory.setBloodType(bloodType);
        inventory.setUnitsAvailable(0);
        inventory.setLowStockThreshold(5);
        return bloodInventoryRepository.save(inventory);
    }
}
