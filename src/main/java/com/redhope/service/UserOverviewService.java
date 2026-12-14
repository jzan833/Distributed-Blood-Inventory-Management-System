package com.redhope.service;

import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.*;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owner-scoped presentation data; appointment approval never implies clinical clearance. */
@Service
@Transactional(readOnly = true)
public class UserOverviewService {
    private final BloodRequestRepository requests;
    private final BloodDonationRepository donations;
    public UserOverviewService(BloodRequestRepository requests, BloodDonationRepository donations) {
        this.requests = requests; this.donations = donations;
    }
    public record Activity(String kind, Long id, String hospital, LocalDateTime submittedAt, String status) {}
    public record Overview(List<BloodRequest> requests, List<BloodDonation> donations,
                           BloodDonation upcoming, long completedDonations, List<Activity> recent) {
        public Overview(List<BloodRequest> requests, List<BloodDonation> donations, BloodDonation upcoming, long completedDonations) {
            this(requests, donations, upcoming, completedDonations, List.of());
        }
    }
    public Overview overview(User actor) {
        if (actor == null || actor.getId() == null || actor.getRole() != Role.ROLE_USER || actor.getStatus() != UserStatus.ACTIVE)
            throw new AccessDeniedException("Active user required.");
        return summarize(requests.findByRequesterWithHospitalOrderByRequestedAtDesc(actor),
                donations.findByDonorWithHospitalOrderByRequestedAtDesc(actor), LocalDateTime.now());
    }
    static Overview summarize(List<BloodRequest> requests, List<BloodDonation> donations, LocalDateTime now) {
        var activeRequests = requests.stream().filter(r -> Set.of(RequestStatus.PENDING,
                RequestStatus.INFORMATION_REQUESTED, RequestStatus.APPROVED).contains(r.getStatus()))
                .sorted(Comparator.comparingInt((BloodRequest r) -> r.getStatus() == RequestStatus.INFORMATION_REQUESTED ? 0 : 1)
                        .thenComparing(BloodRequest::getRequestedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(3).toList();
        var activeDonations = donations.stream().filter(d -> Set.of(DonationStatus.PENDING,
                DonationStatus.INFORMATION_REQUESTED, DonationStatus.ALTERNATIVE_PROPOSED, DonationStatus.APPROVED).contains(d.getStatus()))
                .sorted(Comparator.comparingInt((BloodDonation d) -> Set.of(DonationStatus.INFORMATION_REQUESTED,
                        DonationStatus.ALTERNATIVE_PROPOSED).contains(d.getStatus()) ? 0 : 1)
                        .thenComparing(BloodDonation::getRequestedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(3).toList();
        var upcoming = donations.stream().filter(d -> d.getStatus() == DonationStatus.APPROVED && d.getPreferredDate() != null
                        && d.getPreferredTime() != null && !LocalDateTime.of(d.getPreferredDate(), d.getPreferredTime()).isBefore(now))
                .min(Comparator.comparing(BloodDonation::getPreferredDate).thenComparing(BloodDonation::getPreferredTime)).orElse(null);
        var recent = new ArrayList<Activity>();
        requests.forEach(r -> recent.add(new Activity("requests", r.getId(),
                r.getHospital() == null ? "" : r.getHospital().getName(), r.getRequestedAt(),
                r.isCancellationRequested() ? "CANCELLATION_REQUESTED" : r.getStatus().name())));
        donations.forEach(d -> recent.add(new Activity("donations",d.getId(),d.getHospital() == null ? "" : d.getHospital().getName(),d.getRequestedAt(),d.getStatus().name())));
        var ordered = recent.stream().sorted(Comparator.comparing(Activity::submittedAt,
                Comparator.nullsLast(Comparator.reverseOrder()))).limit(4).toList();
        return new Overview(activeRequests, activeDonations, upcoming,
                donations.stream().filter(d -> d.getStatus() == DonationStatus.COMPLETED).count(), ordered);
    }
}
