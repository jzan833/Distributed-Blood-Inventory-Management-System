package com.redhope.service;

import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.security.access.AccessDeniedException;

class UserOverviewServiceTest {
    BloodDonation donation(DonationStatus status, LocalDateTime when) {
        var d = new BloodDonation(); d.setStatus(status); d.setRequestedAt(when.minusDays(1));
        d.setPreferredDate(when.toLocalDate()); d.setPreferredTime(when.toLocalTime()); return d;
    }
    @Test void upcomingExcludesUnconfirmedAndPastAppointmentsAndPrioritizesActions() {
        var now=LocalDateTime.of(2026,12,13,12,0);
        var preferred=donation(DonationStatus.PENDING,now.plusHours(1));
        var alternative=donation(DonationStatus.ALTERNATIVE_PROPOSED,now.plusHours(2));
        var past=donation(DonationStatus.APPROVED,now.minusMinutes(1));
        var confirmed=donation(DonationStatus.APPROVED,now.plusDays(1));
        var later=donation(DonationStatus.APPROVED,now.plusDays(2));
        var completed=donation(DonationStatus.COMPLETED,now.minusDays(2));
        var info=new BloodRequest(); info.setStatus(RequestStatus.INFORMATION_REQUESTED);
        var pending=new BloodRequest(); pending.setStatus(RequestStatus.PENDING);
        var closed=new BloodRequest(); closed.setStatus(RequestStatus.CANCELLED);
        var result=UserOverviewService.summarize(List.of(pending,closed,info),List.of(preferred,alternative,past,confirmed,later,completed),now);
        assertSame(confirmed,result.upcoming());assertSame(info,result.requests().getFirst());
        assertSame(alternative,result.donations().getFirst());assertEquals(3,result.donations().size());
        assertEquals(1,result.completedDonations());assertFalse(result.requests().contains(closed));
    }
    @Test void emptyAndUnknownAppointmentTimeDoNotInventAnUpcomingVisit() {
        var now=LocalDateTime.now();var d=donation(DonationStatus.APPROVED,now.plusDays(1));d.setPreferredTime(null);
        assertNull(UserOverviewService.summarize(List.of(),List.of(d),now).upcoming());
        assertEquals(0,UserOverviewService.summarize(List.of(),List.of(),now).completedDonations());
    }
    @Test void usesAuthenticatedOwnerAndRejectsOtherRolesBeforeRepositoryAccess() {
        var requests=mock(BloodRequestRepository.class);var donations=mock(BloodDonationRepository.class);
        var service=new UserOverviewService(requests,donations);var user=new User();user.setId(12L);user.setRole(Role.ROLE_USER);user.setStatus(UserStatus.ACTIVE);
        when(requests.findByRequesterWithHospitalOrderByRequestedAtDesc(user)).thenReturn(List.of());
        when(donations.findByDonorWithHospitalOrderByRequestedAtDesc(user)).thenReturn(List.of());
        service.overview(user);verify(requests).findByRequesterWithHospitalOrderByRequestedAtDesc(user);verify(donations).findByDonorWithHospitalOrderByRequestedAtDesc(user);
        clearInvocations(requests,donations);user.setRole(Role.ROLE_SUPER_ADMIN);
        assertThrows(AccessDeniedException.class,()->service.overview(user));verifyNoInteractions(requests,donations);
    }
}
