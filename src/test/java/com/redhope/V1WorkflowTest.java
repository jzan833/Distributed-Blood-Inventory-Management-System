package com.redhope;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.util.Optional;

import com.redhope.dto.EligibilityDTO;
import com.redhope.dto.request.BloodRequestDTO;
import com.redhope.dto.request.DonationDTO;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import com.redhope.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** Synthetic, in-memory collaborators: no Spring context or external services. */
class V1WorkflowTest {
    BloodDonationRepository donations = mock(BloodDonationRepository.class);
    BloodRequestRepository requests = mock(BloodRequestRepository.class);
    BloodInventoryRepository inventory = mock(BloodInventoryRepository.class);
    HospitalRepository hospitals = mock(HospitalRepository.class);
    UserRepository users = mock(UserRepository.class);
    NotificationService notifications = mock(NotificationService.class);
    ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    DonationService donationService = new DonationService(donations, hospitals, users, inventory, notifications, mock(DonationEventRepository.class));
    BloodRequestService requestService = new BloodRequestService(requests, hospitals, inventory, events, notifications, mock(RequestEventRepository.class), false);
    InventoryAdjustmentRepository adjustmentHistory = mock(InventoryAdjustmentRepository.class);
    InventoryService inventoryService = new InventoryService(inventory, hospitals, adjustmentHistory);
    Hospital hospital = new Hospital();
    User donor = new User();

    @BeforeEach void fixtures() {
        hospital.setId(1L);
        hospital.setName("Synthetic hospital");
        donor.setBloodType(BloodType.O_POSITIVE); donor.setId(10L);
        when(hospitals.findById(1L)).thenReturn(Optional.of(hospital));
        when(hospitals.findLockedById(1L)).thenReturn(Optional.of(hospital));
    }

    @Test void ninetyDayBoundaryAndDisplayAgree() {
        assertTrue(donationService.isEligibleToDonate(donor));
        assertTrue(new EligibilityDTO(donor).isEligible());
        for (int days : new int[]{89, 90, 91}) {
            donor.setLastDonationDate(LocalDate.now().minusDays(days));
            boolean expected = days >= 90;
            assertEquals(expected, donationService.isEligibleToDonate(donor));
            assertEquals(expected, new EligibilityDTO(donor).isEligible());
            assertEquals(expected ? 0 : 1, donationService.getDaysUntilEligible(donor));
        }
    }

    @Test void donationCompletionRecordsVisitAndSeparateUsableCheckAddsStockOnce() {
        DonationDTO form = new DonationDTO();
        form.setHospitalId(1L);
        form.setPreferredDate(LocalDate.now().plusDays(1));
        form.setPreferredTime(java.time.LocalTime.NOON);
        form.setHealthChecklistPassed(true);
        when(users.findLockedById(donor.getId())).thenReturn(Optional.of(donor));
        when(donations.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        BloodDonation donation = donationService.createDonation(form, donor);
        assertEquals(DonationStatus.PENDING, donation.getStatus());
        assertSame(donor, donation.getDonor());
        var owner = mock(BloodDonationRepository.Ownership.class);
        when(owner.getHospitalId()).thenReturn(1L); when(owner.getDonorId()).thenReturn(donor.getId());
        when(donations.findOwnership(2L)).thenReturn(Optional.of(owner));
        when(donations.findLockedById(2L)).thenReturn(Optional.of(donation));
        User admin = new User(); admin.setRole(Role.ROLE_HOSPITAL_ADMIN); admin.setHospitalId(1L);
        donationService.approveDonation(2L, hospital, admin, "Synthetic approval");
        donation.setPreferredDate(LocalDate.now());
        donationService.completeDonation(2L, hospital, admin, BloodType.O_POSITIVE, "Synthetic completed visit");
        assertEquals(DonationStatus.COMPLETED, donation.getStatus());
        assertEquals(LocalDate.now(), donor.getLastDonationDate());
        verifyNoInteractions(inventory);
        BloodInventory row = new BloodInventory(); row.setUnitsAvailable(2);
        when(inventory.findLockedStock(hospital, BloodType.O_POSITIVE)).thenReturn(Optional.of(row));
        donationService.checkDonation(2L, hospital, admin, true, "Synthetic usable confirmation");
        assertEquals(3, row.getUnitsAvailable());
        assertThrows(IllegalArgumentException.class, () -> donationService.checkDonation(2L, hospital, admin, true, "Repeated"));
        verify(inventory, times(1)).saveAndFlush(row);
    }

    @Test void recentDonorCannotCreateDonation() {
        donor.setLastDonationDate(LocalDate.now().minusDays(89));
        DonationDTO form = new DonationDTO(); form.setHealthChecklistPassed(true);
        assertThrows(IllegalArgumentException.class, () -> donationService.createDonation(form, donor));
        verifyNoInteractions(hospitals, donations);
    }

    @Test void donationRejectsMissingOrFalseChecklistAtServiceBoundary() {
        DonationDTO form = new DonationDTO();
        assertThrows(IllegalArgumentException.class, () -> donationService.createDonation(form, donor));
        form.setHealthChecklistPassed(false);
        assertThrows(IllegalArgumentException.class, () -> donationService.createDonation(form, donor));
        verifyNoInteractions(donations);
    }

    @Test void suspendedHospitalRejectsNewRequestsWithoutSaving() {
        hospital.setStatus(HospitalStatus.SUSPENDED);
        BloodRequestDTO form = new BloodRequestDTO(); form.setHospitalId(1L);
        assertThrows(IllegalArgumentException.class, () -> requestService.createBloodRequest(form, donor));
        verifyNoInteractions(requests, inventory, events, notifications);
    }

    @Test void checklistFormValidationRejectsNullAndFalseAndAcceptsTrue() {
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            DonationDTO form = new DonationDTO();
            form.setHospitalId(1L); form.setPreferredDate(LocalDate.now().plusDays(1));
            form.setPreferredTime(java.time.LocalTime.NOON);
            assertFalse(validator.validate(form).isEmpty());
            form.setHealthChecklistPassed(false);
            assertFalse(validator.validate(form).isEmpty());
            form.setHealthChecklistPassed(true);
            assertTrue(validator.validate(form).isEmpty());
        }
    }

    @Test void requestCreationApprovalAndHospitalOwnership() {
        BloodRequestDTO form = new BloodRequestDTO();
        form.setHospitalId(1L);
        form.setBloodType(BloodType.O_POSITIVE.name());
        form.setUrgency(Urgency.NORMAL.name());
        form.setMedicalReason("Synthetic request reason for testing");
        form.setQuantity(1); form.setRegion("Synthetic Region"); form.setContactPhone("5550100"); form.setNeededDate(LocalDate.now());
        when(requests.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        BloodRequest request = requestService.createBloodRequest(form, donor);
        assertEquals(RequestStatus.PENDING, request.getStatus());
        assertSame(donor, request.getRequester());
        when(requests.findById(3L)).thenReturn(Optional.of(request));
        User admin = new User(); admin.setId(11L); admin.setRole(Role.ROLE_HOSPITAL_ADMIN); admin.setHospitalId(1L);
        User outsider = new User(); outsider.setRole(Role.ROLE_HOSPITAL_ADMIN); outsider.setHospitalId(2L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> requestService.approveRequest(3L, hospital, outsider, "Synthetic review"));
        when(requests.findLockedById(3L)).thenReturn(Optional.of(request));
        BloodInventory stock = new BloodInventory(); stock.setUnitsAvailable(3);
        when(inventory.findLockedStock(hospital, BloodType.O_POSITIVE)).thenReturn(Optional.of(stock));
        requestService.approveRequest(3L, hospital, admin, "Synthetic review");
        assertEquals(RequestStatus.APPROVED, request.getStatus());
        assertEquals(2, stock.getUnitsAvailable()); assertEquals(1, stock.getUnitsReserved());
        verifyNoInteractions(notifications); // Direct unit calls have no committed transaction.

    }

    @Test void inventoryUpdateRejectsNegativeStockAndPersistsValue() {
        donor.setRole(Role.ROLE_HOSPITAL_ADMIN); donor.setHospitalId(1L);
        BloodInventory row = new BloodInventory(); row.setUnitsAvailable(2);
        when(inventory.findByHospitalAndBloodType(hospital, BloodType.O_POSITIVE)).thenReturn(Optional.of(row));
        when(inventory.saveAndFlush(row)).thenReturn(row);
        when(hospitals.findLockedById(1L)).thenReturn(Optional.of(hospital));
        assertThrows(IllegalArgumentException.class, () -> inventoryService.updateStock(hospital, BloodType.O_POSITIVE, -1, 5, 0, "Count", donor));
        assertEquals(7, inventoryService.updateStock(hospital, BloodType.O_POSITIVE, 7, 5, 0, "Count", donor).getUnitsAvailable());
        verify(inventory).saveAndFlush(row);
        var saved = org.mockito.ArgumentCaptor.forClass(InventoryAdjustment.class);
        verify(adjustmentHistory).save(saved.capture());
        assertEquals(2, saved.getValue().getPreviousUnits());
        assertEquals(7, saved.getValue().getNewUnits());
        assertEquals("Count", saved.getValue().getReason());
        assertNotNull(row.getConfirmedAt());
    }

    @Test void staleOrUnexplainedStockChangesAreRejected() {
        donor.setRole(Role.ROLE_HOSPITAL_ADMIN); donor.setHospitalId(1L);
        BloodInventory row = new BloodInventory(); row.setUnitsAvailable(4); row.setVersion(2L);
        when(hospitals.findLockedById(1L)).thenReturn(Optional.of(hospital));
        when(inventory.findByHospitalAndBloodType(hospital, BloodType.O_POSITIVE)).thenReturn(Optional.of(row));
        assertThrows(IllegalArgumentException.class, () -> inventoryService.updateStock(hospital, BloodType.O_POSITIVE, 5, 5, 1, "Count", donor));
        assertThrows(IllegalArgumentException.class, () -> inventoryService.updateStock(hospital, BloodType.O_POSITIVE, 5, 5, 2, "  ", donor));
        assertEquals(4, row.getUnitsAvailable());
        verifyNoInteractions(adjustmentHistory);
    }

    @Test void suspendedHospitalOrBannedAdminCannotChangeInventory() {
        donor.setRole(Role.ROLE_HOSPITAL_ADMIN); donor.setHospitalId(1L);
        hospital.setStatus(HospitalStatus.SUSPENDED);
        assertThrows(IllegalArgumentException.class, () -> inventoryService.updateStock(hospital, BloodType.O_POSITIVE, 1, 5, 0, "Count", donor));
        hospital.setStatus(HospitalStatus.ACTIVE); donor.setStatus(UserStatus.BANNED);
        assertThrows(IllegalArgumentException.class, () -> inventoryService.updateStock(hospital, BloodType.O_POSITIVE, 1, 5, 0, "Count", donor));
        verifyNoInteractions(inventory, adjustmentHistory);
    }

    @Test void crossHospitalInventoryWritesAreDenied() {
        donor.setRole(Role.ROLE_HOSPITAL_ADMIN); donor.setHospitalId(2L);
        assertThrows(IllegalArgumentException.class, () -> inventoryService.updateStock(hospital, BloodType.O_POSITIVE, 1, 5, 0, "Count", donor));
        assertThrows(IllegalArgumentException.class, () -> inventoryService.updateThreshold(hospital, BloodType.O_POSITIVE, 1, donor));
        verifyNoInteractions(inventory);
    }
}
