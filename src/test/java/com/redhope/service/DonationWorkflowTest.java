package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.redhope.dto.request.DonationDTO;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.*;
import java.util.Optional;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.*;

/** No network: real workflow rules, mocked persistence and mail. */
class DonationWorkflowTest {
    BloodDonationRepository rows = mock(BloodDonationRepository.class);
    HospitalRepository hospitals = mock(HospitalRepository.class);
    UserRepository users = mock(UserRepository.class);
    BloodInventoryRepository stock = mock(BloodInventoryRepository.class);
    NotificationService mail = mock(NotificationService.class);
    DonationEventRepository events = mock(DonationEventRepository.class);
    DonationService service = new DonationService(rows, hospitals, users, stock, mail, events);
    Hospital hospital = new Hospital(); User donor = new User(); User admin = new User();
    BloodDonation donation = new BloodDonation(); BloodInventory inventory = new BloodInventory();
    @BeforeEach void setup() {
        hospital.setId(1L); donor.setId(2L); donor.setEmail("synthetic@example.test"); donor.setBloodType(BloodType.O_POSITIVE);
        admin.setId(3L); admin.setRole(Role.ROLE_HOSPITAL_ADMIN); admin.setHospitalId(1L);
        donation.setId(4L); donation.setHospital(hospital); donation.setDonor(donor);
        donation.setPreferredDate(LocalDate.now().plusDays(1)); donation.setPreferredTime(LocalTime.NOON);
        inventory.setUnitsAvailable(3); inventory.setUnitsReserved(2); inventory.setConfirmedAt(LocalDateTime.now());
        var owner = mock(BloodDonationRepository.Ownership.class);
        when(owner.getHospitalId()).thenReturn(1L); when(owner.getDonorId()).thenReturn(2L);
        when(rows.findOwnership(4L)).thenReturn(Optional.of(owner));
        when(rows.findLockedById(4L)).thenReturn(Optional.of(donation));
        when(rows.findDetailedById(4L)).thenReturn(Optional.of(donation));
        when(rows.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(hospitals.findLockedById(1L)).thenReturn(Optional.of(hospital));
        when(users.findLockedById(2L)).thenReturn(Optional.of(donor));
        when(stock.findLockedStock(hospital, BloodType.A_POSITIVE)).thenReturn(Optional.of(inventory));
    }
    DonationDTO form() {
        var form = new DonationDTO(); form.setHospitalId(1L); form.setPreferredDate(LocalDate.now().plusDays(1));
        form.setPreferredTime(LocalTime.NOON); form.setHealthChecklistPassed(true); return form;
    }
    void complete() {
        service.approveDonation(4L, hospital, admin, "Operational approval"); donation.setPreferredDate(LocalDate.now());
        service.completeDonation(4L, hospital, admin, BloodType.A_POSITIVE, "Visit recorded");
    }
    @Test void requiredDateTimeChecklistAndActiveHospitalValidatedInService() {
        var form = form(); form.setPreferredTime(null);
        assertThrows(IllegalArgumentException.class, () -> service.createDonation(form, donor));
        form.setPreferredTime(LocalTime.NOON); form.setPreferredDate(LocalDate.now());
        assertThrows(IllegalArgumentException.class, () -> service.createDonation(form, donor));
        form.setPreferredDate(LocalDate.now().plusDays(1)); form.setHealthChecklistPassed(null);
        assertThrows(IllegalArgumentException.class, () -> service.createDonation(form, donor));
        hospital.setStatus(HospitalStatus.SUSPENDED); form.setHealthChecklistPassed(true);
        assertThrows(IllegalArgumentException.class, () -> service.createDonation(form, donor));
        verify(rows, never()).saveAndFlush(any()); verifyNoInteractions(events, stock, mail);
    }
    @Test void creationKeepsReturnedManagedEntityForEvent() {
        BloodDonation managed = new BloodDonation(); managed.setId(9L); managed.setDonor(donor);
        when(rows.saveAndFlush(any())).thenReturn(managed);
        assertSame(managed, service.createDonation(form(), donor));
        var captured = org.mockito.ArgumentCaptor.forClass(DonationEvent.class); verify(events).saveAndFlush(captured.capture());
        assertSame(managed, captured.getValue().getDonation());
    }
    @Test void intervalBlocksAt89AndAllows90And91IncludingPersistedDonor() {
        for (int days : new int[]{89,90,91}) {
            donor.setLastDonationDate(LocalDate.now().minusDays(days));
            assertEquals(days >= 90, service.isEligibleToDonate(donor));
            if (days == 89) assertThrows(IllegalArgumentException.class, () -> service.createDonation(form(), donor));
            else service.createDonation(form(), donor);
        }
        User stale = new User(); stale.setId(2L);
        donor.setLastDonationDate(LocalDate.now());
        assertThrows(IllegalArgumentException.class, () -> service.createDonation(form(), stale));
    }
    @Test void informationResponseReturnsToHospitalReviewAndRequiresReason() {
        assertThrows(IllegalArgumentException.class, () -> service.requestInformation(4L, hospital, admin, " "));
        // Mockito entities do not roll back mutations; use a fresh status for the next action.
        donation.setStatus(DonationStatus.PENDING);
        service.requestInformation(4L, hospital, admin, "Please confirm appointment details");
        assertEquals(DonationStatus.INFORMATION_REQUESTED, donation.getStatus());
        service.respond(4L, donor, "Confirmed requested information");
        assertEquals(DonationStatus.PENDING, donation.getStatus()); verifyNoInteractions(stock);
    }
    @Test void rescheduleRemovesApprovalAndAlternativeNeedsExplicitDonorAcceptance() {
        service.approveDonation(4L, hospital, admin, "Approved");
        service.reschedule(4L, donor, LocalDate.now().plusDays(2), LocalTime.of(10,0), "Date change");
        assertEquals(DonationStatus.PENDING, donation.getStatus());
        service.proposeAlternative(4L, hospital, admin, LocalDate.now().plusDays(3), LocalTime.of(11,0), "Hospital alternative");
        assertEquals(DonationStatus.ALTERNATIVE_PROPOSED, donation.getStatus());
        assertEquals(LocalDate.now().plusDays(2), donation.getPreferredDate());
        assertThrows(IllegalArgumentException.class, () -> service.approveDonation(4L, hospital, admin, "Cannot bypass donor"));
        service.acceptAlternative(4L, donor, "Accepted");
        assertEquals(DonationStatus.APPROVED, donation.getStatus()); assertNull(donation.getProposedDate());
        assertEquals(LocalDate.now().plusDays(3), donation.getPreferredDate());
        assertThrows(IllegalArgumentException.class, () -> service.acceptAlternative(4L, donor, "Replay"));
    }
    @Test void alternativeCanBeDeclinedOrCancelledWithoutStockMovement() {
        service.proposeAlternative(4L, hospital, admin, LocalDate.now().plusDays(3), LocalTime.NOON, "Alternative");
        service.declineAlternative(4L, donor, "Declined"); assertEquals(DonationStatus.PENDING, donation.getStatus());
        service.cancelByDonor(4L, donor, "Cancelled"); assertEquals(DonationStatus.CANCELLED, donation.getStatus());
        assertThrows(IllegalArgumentException.class, () -> service.reschedule(4L, donor, LocalDate.now().plusDays(4), LocalTime.NOON, "Closed"));
        verifyNoInteractions(stock);
    }
    @Test void completionRecordsIntervalAndConfirmedTypeWithoutStockThenUsableCheckAddsOnce() {
        complete(); assertEquals(DonationStatus.COMPLETED, donation.getStatus());
        assertEquals(DonationCheckResult.AWAITING, donation.getCheckResult());
        assertEquals(LocalDate.now(), donor.getLastDonationDate()); verifyNoInteractions(stock);
        // Donor profile is O+, but hospital-confirmed collection was A+.
        service.checkDonation(4L, hospital, admin, true, "Usable check recorded");
        assertEquals(4, inventory.getUnitsAvailable()); assertEquals(2, inventory.getUnitsReserved()); assertNull(inventory.getConfirmedAt());
        assertEquals(DonationCheckResult.PASSED, donation.getCheckResult());
        assertThrows(IllegalArgumentException.class, () -> service.checkDonation(4L, hospital, admin, true, "Replay"));
        assertThrows(IllegalArgumentException.class, () -> service.completeDonation(4L, hospital, admin, BloodType.A_POSITIVE, "Replay"));
        verify(stock, times(1)).saveAndFlush(inventory);
    }
    @Test void failedCheckRetainsRecordWithoutStockOrDetailedMedicalTimeline() {
        complete(); service.checkDonation(4L, hospital, admin, false, "PRIVATE_CLINICAL_FINDING");
        assertEquals(DonationStatus.COMPLETED, donation.getStatus()); assertEquals(DonationCheckResult.FAILED, donation.getCheckResult());
        assertNotNull(donation.getCheckedAt()); verifyNoInteractions(stock);
        var capture = org.mockito.ArgumentCaptor.forClass(DonationEvent.class); verify(events, atLeastOnce()).saveAndFlush(capture.capture());
        String reason = capture.getValue().getReason(); assertFalse(reason.contains("PRIVATE_CLINICAL_FINDING")); assertTrue(reason.contains("Contact the hospital"));
    }
    @Test void missingInventoryAndLegacyCompletionCannotManufactureStock() {
        complete(); when(stock.findLockedStock(any(), any())).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> service.checkDonation(4L, hospital, admin, true, "Check"));
        assertEquals(DonationCheckResult.AWAITING, donation.getCheckResult());
        donation.setCheckResult(DonationCheckResult.NOT_RECORDED);
        assertThrows(IllegalArgumentException.class, () -> service.checkDonation(4L, hospital, admin, true, "Legacy"));
        verify(stock, never()).saveAndFlush(any());
    }
    @Test void futureVisitAndSecondRecentCompletionAreBlocked() {
        service.approveDonation(4L, hospital, admin, "Approved");
        assertThrows(IllegalArgumentException.class, () -> service.completeDonation(4L, hospital, admin, BloodType.A_POSITIVE, "Early"));
        donation.setPreferredDate(LocalDate.now()); donor.setLastDonationDate(LocalDate.now());
        assertThrows(IllegalArgumentException.class, () -> service.completeDonation(4L, hospital, admin, BloodType.A_POSITIVE, "Too recent"));
        verifyNoInteractions(stock);
    }
    @Test void outsidersOtherHospitalsSuperAdminAndBannedDonorDenied() {
        User outsider = new User(); outsider.setId(99L);
        User otherHospital = new User(); otherHospital.setRole(Role.ROLE_HOSPITAL_ADMIN); otherHospital.setHospitalId(99L);
        User superAdmin = new User(); superAdmin.setRole(Role.ROLE_SUPER_ADMIN);
        for (User actor : new User[]{outsider,otherHospital,superAdmin}) {
            assertThrows(AccessDeniedException.class, () -> service.getVisibleDonation(4L, actor));
            assertThrows(AccessDeniedException.class, () -> service.getTimeline(4L, actor));
            assertThrows(AccessDeniedException.class, () -> service.cancelByDonor(4L, actor, "Unauthorized"));
        }
        assertThrows(AccessDeniedException.class, () -> service.approveDonation(4L, hospital, donor, "Wrong role"));
        donor.setStatus(UserStatus.BANNED); assertThrows(AccessDeniedException.class, () -> service.getVisibleDonation(4L, donor));
        verifyNoInteractions(stock, events);
    }
    @Test void suspensionBlocksHospitalWritesButDonorCanCancel() {
        hospital.setStatus(HospitalStatus.SUSPENDED);
        assertThrows(IllegalArgumentException.class, () -> service.approveDonation(4L, hospital, admin, "Blocked"));
        assertThrows(IllegalArgumentException.class, () -> service.reschedule(4L, donor, LocalDate.now().plusDays(2), LocalTime.NOON, "Blocked"));
        service.cancelByDonor(4L, donor, "Cancel suspended appointment"); assertEquals(DonationStatus.CANCELLED, donation.getStatus());
    }
    @Test void mailDispatchRunsOnlyAfterCommitAndFailureDoesNotChangeWebsiteStatus() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.approveDonation(4L, hospital, admin, "Approved"); verifyNoInteractions(mail);
            doThrow(new IllegalStateException("Synthetic failure")).when(mail).notifyDonorOfStatusChange(any(), any());
            for (var callback : TransactionSynchronizationManager.getSynchronizations()) assertDoesNotThrow(callback::afterCommit);
            assertEquals(DonationStatus.APPROVED, donation.getStatus()); verify(mail).notifyDonorOfStatusChange(any(), isNull());
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }
}
