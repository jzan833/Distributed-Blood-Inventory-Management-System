package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.redhope.dto.request.BloodRequestDTO;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;

/** No context, network, database or SMTP. Real persistence/races are opt-in separately. */
class RequestReservationTest {
    BloodRequestRepository rows = mock(BloodRequestRepository.class);
    HospitalRepository hospitals = mock(HospitalRepository.class);
    BloodInventoryRepository stock = mock(BloodInventoryRepository.class);
    RequestEventRepository history = mock(RequestEventRepository.class);
    NotificationService mail = mock(NotificationService.class);
    BloodRequestService service = new BloodRequestService(rows, hospitals, stock,
            mock(ApplicationEventPublisher.class), mail, history, true);
    Hospital hospital = new Hospital(); User user = new User(); User admin = new User();
    BloodRequest request = new BloodRequest(); BloodInventory inventory = new BloodInventory();
    @BeforeEach void setup() {
        hospital.setId(1L); user.setId(2L); admin.setId(3L); admin.setRole(Role.ROLE_HOSPITAL_ADMIN); admin.setHospitalId(1L);
        request.setId(4L); request.setHospital(hospital); request.setRequester(user); request.setBloodType(BloodType.O_POSITIVE); request.setQuantity(2);
        inventory.setUnitsAvailable(3); inventory.setConfirmedAt(java.time.LocalDateTime.now());
        when(hospitals.findLockedById(1L)).thenReturn(Optional.of(hospital));
        when(rows.findLockedById(4L)).thenReturn(Optional.of(request));
        when(rows.findDetailedById(4L)).thenReturn(Optional.of(request));
        when(rows.findHospitalId(4L)).thenReturn(Optional.of(1L));
        when(stock.findLockedStock(hospital, BloodType.O_POSITIVE)).thenReturn(Optional.of(inventory));
        when(rows.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
    }
    private BloodRequestDTO form() {
        var form = new BloodRequestDTO(); form.setHospitalId(1L); form.setBloodType("O_POSITIVE"); form.setUrgency("NORMAL");
        form.setQuantity(2); form.setRegion("Synthetic Region"); form.setContactPhone("5550100");
        form.setNeededDate(LocalDate.now()); form.setMedicalReason("Brief synthetic reason"); return form;
    }
    @Test void requiredFieldsValidatedEvenWithoutMvc() {
        var form = form(); form.setQuantity(0);
        assertThrows(IllegalArgumentException.class, () -> service.createBloodRequest(form, user));
        form.setQuantity(2); form.setNeededDate(LocalDate.now().minusDays(1));
        assertThrows(IllegalArgumentException.class, () -> service.createBloodRequest(form, user));
        form.setNeededDate(LocalDate.now()); form.setContactPhone(" ");
        assertThrows(IllegalArgumentException.class, () -> service.createBloodRequest(form, user));
        form.setContactPhone("5550100"); form.setMedicalReason(" ");
        assertThrows(IllegalArgumentException.class, () -> service.createBloodRequest(form, user));
        verifyNoInteractions(rows, history);
    }
    @Test void selfNeedsNoEvidenceButOtherPatientDoesAndGateDefaultsClosed() {
        service.createBloodRequest(form(), user); verify(rows).saveAndFlush(any());
        var other = form(); other.setForSelf(false);
        assertThrows(IllegalArgumentException.class, () -> service.createBloodRequest(other, user));
        other.setSyntheticEvidence(true); service.createBloodRequest(other, user);
        var disabled = new BloodRequestService(rows, hospitals, stock, mock(ApplicationEventPublisher.class), mail, history, false);
        assertThrows(IllegalArgumentException.class, () -> disabled.createBloodRequest(other, user));
    }
    @Test void approvalReservesOnlyOnceAndNeedsReasonAndEnoughStock() {
        assertThrows(IllegalArgumentException.class, () -> service.approveRequest(4L, hospital, admin, " "));
        inventory.setUnitsAvailable(1);
        assertThrows(IllegalArgumentException.class, () -> service.approveRequest(4L, hospital, admin, "Reviewed"));
        assertEquals(RequestStatus.PENDING, request.getStatus()); assertEquals(0, inventory.getUnitsReserved());
        inventory.setUnitsAvailable(3); service.approveRequest(4L, hospital, admin, "Reviewed");
        assertEquals(1, inventory.getUnitsAvailable()); assertEquals(2, inventory.getUnitsReserved()); assertNull(inventory.getConfirmedAt());
        assertEquals(2, request.getReservedQuantity());
        assertThrows(IllegalArgumentException.class, () -> service.approveRequest(4L, hospital, admin, "Repeated"));
    }
    @Test void informationAndEvidenceResponseReturnToReview() {
        service.requestInformation(4L, hospital, admin, "Please supply test evidence", true);
        assertEquals(RequestStatus.INFORMATION_REQUESTED, request.getStatus());
        assertThrows(IllegalArgumentException.class, () -> service.approveRequest(4L, hospital, admin, "Reviewed"));
        assertThrows(IllegalArgumentException.class, () -> service.respond(4L, user, "Synthetic response", false));
        service.respond(4L, user, "Synthetic response", true);
        assertEquals(RequestStatus.PENDING, request.getStatus()); assertTrue(request.isSyntheticEvidence());
        service.approveRequest(4L, hospital, admin, "Reviewed evidence");
    }
    @Test void cancellationRequestDoesNotReleaseUntilHospitalReview() {
        service.approveRequest(4L, hospital, admin, "Reviewed");
        service.requestCancellation(4L, user, "No longer needed");
        assertEquals(2, inventory.getUnitsReserved()); assertEquals(1, inventory.getUnitsAvailable());
        assertThrows(IllegalArgumentException.class, () -> service.completeRequest(4L, hospital, admin, "Handed over"));
        assertThrows(IllegalArgumentException.class, () -> service.requestCancellation(4L, user, "Again"));
        service.cancelRequest(4L, hospital, admin, "Hospital reviewed cancellation");
        assertEquals(3, inventory.getUnitsAvailable()); assertEquals(0, inventory.getUnitsReserved());
        assertThrows(IllegalArgumentException.class, () -> service.cancelRequest(4L, hospital, admin, "Again"));
    }
    @Test void cancellationMayBeDeclinedAndCompletionConsumesReservedOnly() {
        service.approveRequest(4L, hospital, admin, "Reviewed"); service.requestCancellation(4L, user, "Cancel please");
        service.declineCancellation(4L, hospital, admin, "Please call the hospital to resolve handover");
        service.completeRequest(4L, hospital, admin, "Blood handed over");
        assertEquals(1, inventory.getUnitsAvailable()); assertEquals(0, inventory.getUnitsReserved());
        assertEquals(RequestStatus.COMPLETED, request.getStatus()); assertEquals(0, request.getReservedQuantity());
        assertThrows(IllegalArgumentException.class, () -> service.completeRequest(4L, hospital, admin, "Again"));
    }
    @Test void rejectionAndPendingCancellationNeverCreateStock() {
        service.rejectRequest(4L, hospital, admin, "Please contact the hospital");
        assertEquals(RequestStatus.REJECTED, request.getStatus()); verifyNoInteractions(stock);
        assertThrows(IllegalArgumentException.class, () -> service.requestCancellation(4L, user, "Cancel"));
    }
    @Test void legacyApprovalCannotCreateStockOrPretendHandover() {
        request.setStatus(RequestStatus.APPROVED); request.setReservedQuantity(0);
        assertThrows(IllegalArgumentException.class, () -> service.completeRequest(4L, hospital, admin, "Handed over"));
        service.cancelRequest(4L, hospital, admin, "Legacy request reconciled externally"); verifyNoInteractions(stock);
    }
    @Test void mismatchedReservationFailsWithoutClosingRequest() {
        request.setStatus(RequestStatus.APPROVED); request.setReservedQuantity(2); inventory.setUnitsReserved(1);
        assertThrows(IllegalArgumentException.class, () -> service.cancelRequest(4L, hospital, admin, "Cancel"));
        assertEquals(RequestStatus.APPROVED, request.getStatus()); assertEquals(3, inventory.getUnitsAvailable());
    }
    @Test void crossUserCrossHospitalAndSuperAdminCannotReadOrAct() {
        User other = new User(); other.setId(9L);
        assertThrows(AccessDeniedException.class, () -> service.respond(4L, other, "response", false));
        assertThrows(AccessDeniedException.class, () -> service.getVisibleRequest(4L, other));
        User outsider = new User(); outsider.setRole(Role.ROLE_HOSPITAL_ADMIN); outsider.setHospitalId(9L);
        assertThrows(AccessDeniedException.class, () -> service.approveRequest(4L, hospital, outsider, "Reviewed"));
        assertThrows(AccessDeniedException.class, () -> service.getVisibleRequest(4L, outsider));
        other.setRole(Role.ROLE_SUPER_ADMIN);
        assertThrows(AccessDeniedException.class, () -> service.getTimeline(4L, other));
        assertThrows(AccessDeniedException.class, () -> service.cancelRequest(4L, hospital, other, "Cancel"));
        assertSame(request, service.getVisibleRequest(4L, user)); assertSame(request, service.getVisibleRequest(4L, admin));
    }
    @Test void suspendedHospitalCannotMakeDecisionsAndBannedUserCannotSubmit() {
        hospital.setStatus(HospitalStatus.SUSPENDED);
        assertThrows(IllegalArgumentException.class, () -> service.approveRequest(4L, hospital, admin, "Reviewed"));
        user.setStatus(UserStatus.BANNED);
        assertThrows(AccessDeniedException.class, () -> service.createBloodRequest(form(), user));
        verifyNoInteractions(stock, history);
    }
}
