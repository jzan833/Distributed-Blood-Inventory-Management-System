package com.redhope.service;

import com.redhope.enums.Role;
import com.redhope.entity.User;
import com.redhope.dto.request.BloodRequestDTO;
import com.redhope.dto.request.DonationDTO;
import com.redhope.repository.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HospitalSelectionTest {
    @Test void directorySubmissionRejectsMissingAndUnpublishedDestinations() {
        var hospitals = mock(HospitalRepository.class);
        var requests = mock(BloodRequestRepository.class);
        var donations = mock(BloodDonationRepository.class);
        var requestService = new BloodRequestService(requests, hospitals,
                mock(BloodInventoryRepository.class), mock(ApplicationEventPublisher.class),
                mock(NotificationService.class), mock(RequestEventRepository.class), false);
        var donationService = new DonationService(donations, hospitals, mock(UserRepository.class),
                mock(BloodInventoryRepository.class), mock(NotificationService.class), mock(DonationEventRepository.class));
        var actor = new User();
        actor.setId(1L);
        actor.setRole(Role.ROLE_USER);
        var request = new BloodRequestDTO();
        var donation = new DonationDTO();
        donation.setHealthChecklistPassed(true);
        for (Long id : List.of(-1L, 2L)) {
            request.setHospitalId(id);
            donation.setHospitalId(id);
            assertThrows(IllegalArgumentException.class, () -> requestService.submitDirectoryRequest(request, actor));
            assertThrows(IllegalArgumentException.class, () -> donationService.submitDirectoryDonation(donation, actor));
            verify(hospitals, times(2)).lockDestination(id);
        }
        verifyNoInteractions(requests, donations);
    }
}
