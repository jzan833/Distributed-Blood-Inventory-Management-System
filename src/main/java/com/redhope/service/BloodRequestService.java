package com.redhope.service;

import com.redhope.dto.request.BloodRequestDTO;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@Transactional
public class BloodRequestService {
    private NotificationOutboxService outbox;
    private final BloodRequestRepository requests;
    private final HospitalRepository hospitals;
    private final BloodInventoryRepository inventory;
    private final ApplicationEventPublisher publisher;
    private final NotificationService notifications;
    private final RequestEventRepository events;
    private final boolean syntheticEvidenceEnabled;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BloodRequestService.class);

    @org.springframework.beans.factory.annotation.Autowired
    public BloodRequestService(BloodRequestRepository requests, HospitalRepository hospitals, BloodInventoryRepository inventory,
            ApplicationEventPublisher publisher, NotificationService notifications, RequestEventRepository events,
            @Value("${redhope.requests.synthetic-evidence-enabled:false}") boolean syntheticEvidenceEnabled, NotificationOutboxService outbox) {
        this(requests,hospitals,inventory,publisher,notifications,events,syntheticEvidenceEnabled); this.outbox=outbox;
    }

    public BloodRequestService(BloodRequestRepository requests, HospitalRepository hospitals,
            BloodInventoryRepository inventory, ApplicationEventPublisher publisher,
            NotificationService notifications, RequestEventRepository events,
            @Value("${redhope.requests.synthetic-evidence-enabled:false}") boolean syntheticEvidenceEnabled) {
        this.requests = requests; this.hospitals = hospitals; this.inventory = inventory;
        this.publisher = publisher; this.notifications = notifications; this.events = events;
        this.syntheticEvidenceEnabled = syntheticEvidenceEnabled;
    }
    public boolean isSyntheticEvidenceEnabled() { return syntheticEvidenceEnabled; }

    public BloodRequest submitDirectoryRequest(BloodRequestDTO dto, User user) {
        requireUser(user);
        Hospital destination = hospitals.lockDestination(dto.getHospitalId())
                .orElseThrow(() -> new IllegalArgumentException("Choose a hospital from the current directory."));
        return createRequest(dto, user, destination);
    }

    public BloodRequest createBloodRequest(BloodRequestDTO dto, User user) {
        requireUser(user);
        Hospital hospital = hospitals.findLockedById(dto.getHospitalId())
                .orElseThrow(() -> new IllegalArgumentException("Selected hospital not found."));
        requireActive(hospital);
        return createRequest(dto, user, hospital);
    }

    private BloodRequest createRequest(BloodRequestDTO dto, User user, Hospital hospital) {
        if (dto.getQuantity() == null || dto.getQuantity() < 1 || dto.getForSelf() == null ||
                dto.getNeededDate() == null || dto.getNeededDate().isBefore(LocalDate.now()))
            throw new IllegalArgumentException("Enter a positive quantity, patient relation and a needed date of today or later.");
        String region = text(dto.getRegion(), 100);
        String phone = text(dto.getContactPhone(), 30);
        if (!phone.matches("[+0-9() .-]{3,30}")) throw new IllegalArgumentException("Enter a valid contact phone.");
        String reason = text(dto.getMedicalReason(), 2000);
        boolean evidence = syntheticEvidence(dto.isSyntheticEvidence());
        if (!dto.getForSelf() && !evidence)
            throw new IllegalArgumentException("Another patient's request requires evidence. Real intake is blocked pending hospital policy agreement; only the synthetic test fixture is supported.");
        BloodRequest request = new BloodRequest();
        request.setRequester(user); request.setHospital(hospital);
        request.setBloodType(BloodType.valueOf(dto.getBloodType())); request.setUrgency(Urgency.valueOf(dto.getUrgency()));
        request.setQuantity(dto.getQuantity()); request.setRegion(region); request.setNeededDate(dto.getNeededDate());
        request.setContactPhone(phone); request.setForSelf(dto.getForSelf()); request.setMedicalReason(reason);
        request.setSyntheticEvidence(evidence);
        if (dto.getDoctorReferralNumber() != null && dto.getDoctorReferralNumber().length() > 100)
            throw new IllegalArgumentException("Referral number must not exceed 100 characters.");
        request.setDoctorReferralNumber(dto.getDoctorReferralNumber());
        if (dto.getDepartmentOrOrganizationName() != null && dto.getDepartmentOrOrganizationName().length() > 150)
            throw new IllegalArgumentException("Department name must be at most 150 characters.");
        if (dto.getDepartmentContactPhone() != null && (dto.getDepartmentContactPhone().length() > 30 || !dto.getDepartmentContactPhone().matches("[+0-9() .-]*")))
            throw new IllegalArgumentException("Enter a valid department phone.");
        request.setDepartmentOrOrganizationName(dto.getDepartmentOrOrganizationName());
        request.setDepartmentContactPhone(dto.getDepartmentContactPhone());
        request = requests.saveAndFlush(request);
        record(request, user, "SUBMITTED", "Request submitted for hospital review.");
        // Public urgent announcements require the hospital's explicit reviewed publication (T10).
        return request;
    }

    public BloodRequest approveRequest(Long id, Hospital hospital, User admin, String reason) {
        BloodRequest request = hospitalRequest(id, hospital, admin);
        pending(request); reason = text(reason, 2000);
        if (request.isCancellationRequested()) throw new IllegalArgumentException("Review the cancellation request before approving.");
        if ((request.isEvidenceRequired() || !request.isForSelf()) && !request.isSyntheticEvidence())
            throw new IllegalArgumentException("Requested evidence must be supplied before approval.");
        BloodInventory stock = stock(request);
        if (stock.getUnitsAvailable() < request.getQuantity()) throw new IllegalArgumentException("Insufficient available stock.");
        stock.setUnitsAvailable(stock.getUnitsAvailable() - request.getQuantity());
        stock.setUnitsReserved(Math.addExact(stock.getUnitsReserved(), request.getQuantity())); stock.setConfirmedAt(null);
        inventory.saveAndFlush(stock);
        request.setReservedQuantity(request.getQuantity()); request.setStatus(RequestStatus.APPROVED);
        return finish(request, admin, "APPROVED", reason);
    }
    public BloodRequest rejectRequest(Long id, Hospital hospital, User admin, String reason) {
        BloodRequest request = hospitalRequest(id, hospital, admin); reviewable(request);
        reason = text(reason, 1000); request.setRejectionReason(reason);
        request.setStatus(RequestStatus.REJECTED); request.setCancellationRequested(false);
        return finish(request, admin, "REJECTED", reason);
    }
    public BloodRequest requestInformation(Long id, Hospital hospital, User admin, String reason, boolean evidenceRequired) {
        BloodRequest request = hospitalRequest(id, hospital, admin); reviewable(request); reason = text(reason, 2000);
        request.setEvidenceRequired(request.isEvidenceRequired() || evidenceRequired);
        request.setStatus(RequestStatus.INFORMATION_REQUESTED);
        return finish(request, admin, evidenceRequired ? "EVIDENCE_REQUESTED" : "INFORMATION_REQUESTED", reason);
    }
    public BloodRequest respond(Long id, User user, String response, boolean attachSyntheticEvidence) {
        BloodRequest request = userRequest(id, user);
        if (request.getStatus() != RequestStatus.INFORMATION_REQUESTED) throw new IllegalArgumentException("No information response is currently requested.");
        response = text(response, 2000);
        if (attachSyntheticEvidence) request.setSyntheticEvidence(syntheticEvidence(true));
        if (request.isEvidenceRequired() && !request.isSyntheticEvidence())
            throw new IllegalArgumentException("Evidence is required. Only the synthetic test fixture is supported pending hospital policy agreement.");
        request.setStatus(RequestStatus.PENDING);
        return finish(request, user, "INFORMATION_SUPPLIED", response);
    }
    public BloodRequest requestCancellation(Long id, User user, String reason) {
        BloodRequest request = userRequest(id, user); ongoing(request); reason = text(reason, 2000);
        if (request.isCancellationRequested()) throw new IllegalArgumentException("Cancellation is already awaiting hospital review.");
        request.setCancellationRequested(true);
        return finish(request, user, "CANCELLATION_REQUESTED", reason);
    }
    public BloodRequest declineCancellation(Long id, Hospital hospital, User admin, String reason) {
        BloodRequest request = hospitalRequest(id, hospital, admin); ongoing(request); reason = text(reason, 2000);
        if (!request.isCancellationRequested()) throw new IllegalArgumentException("No cancellation is awaiting review.");
        request.setCancellationRequested(false);
        return finish(request, admin, "CANCELLATION_DECLINED", reason);
    }
    public BloodRequest cancelRequest(Long id, Hospital hospital, User admin, String reason) {
        BloodRequest request = hospitalRequest(id, hospital, admin); ongoing(request); reason = text(reason, 2000);
        settle(request, true); request.setCancellationRequested(false); request.setStatus(RequestStatus.CANCELLED);
        return finish(request, admin, "CANCELLED", reason);
    }
    public BloodRequest completeRequest(Long id, Hospital hospital, User admin, String reason) {
        BloodRequest request = hospitalRequest(id, hospital, admin);
        if (request.getStatus() != RequestStatus.APPROVED || request.isCancellationRequested())
            throw new IllegalArgumentException("Only approved requests without an outstanding cancellation can be completed.");
        reason = text(reason, 2000);
        if (request.getReservedQuantity() != request.getQuantity())
            throw new IllegalArgumentException("This request has no matching reservation. Contact the hospital to reconcile the legacy record.");
        settle(request, false); request.setStatus(RequestStatus.COMPLETED);
        return finish(request, admin, "COMPLETED", reason);
    }
    private void settle(BloodRequest request, boolean release) {
        int reserved = request.getReservedQuantity();
        if (reserved == 0) return; // Legacy approved records never create stock on cancellation.
        BloodInventory stock = stock(request);
        if (stock.getUnitsReserved() < reserved) throw new IllegalArgumentException("Reservation mismatch; contact the hospital before proceeding.");
        stock.setUnitsReserved(stock.getUnitsReserved() - reserved);
        if (release) stock.setUnitsAvailable(Math.addExact(stock.getUnitsAvailable(), reserved));
        stock.setConfirmedAt(null); inventory.saveAndFlush(stock); request.setReservedQuantity(0);
    }
    private BloodInventory stock(BloodRequest request) {
        return inventory.findLockedStock(request.getHospital(), request.getBloodType())
                .orElseThrow(() -> new IllegalArgumentException("Inventory is missing; contact the hospital."));
    }
    private BloodRequest hospitalRequest(Long id, Hospital hospital, User admin) {
        if (hospital == null || admin == null || admin.getStatus() != UserStatus.ACTIVE ||
                admin.getRole() != Role.ROLE_HOSPITAL_ADMIN || !hospital.getId().equals(admin.getHospitalId()))
            throw new AccessDeniedException("Only the assigned hospital admin may review this request.");
        Hospital locked = hospitals.findLockedById(hospital.getId()).orElseThrow(() -> new IllegalArgumentException("Hospital not found."));
        requireActive(locked);
        BloodRequest request = requests.findLockedById(id).orElseThrow(() -> new IllegalArgumentException("Request not found."));
        if (!request.getHospital().getId().equals(locked.getId())) throw new AccessDeniedException("Request belongs to another hospital.");
        return request;
    }
    private BloodRequest userRequest(Long id, User user) {
        requireUser(user);
        Long hospitalId = requests.findHospitalId(id).orElseThrow(() -> new IllegalArgumentException("Request not found."));
        hospitals.findLockedById(hospitalId).orElseThrow(() -> new IllegalArgumentException("Hospital not found."));
        BloodRequest request = requests.findLockedById(id).orElseThrow(() -> new IllegalArgumentException("Request not found."));
        if (!request.getRequester().getId().equals(user.getId())) throw new AccessDeniedException("Request belongs to another user.");
        return request;
    }
    @Transactional(readOnly = true)
    public BloodRequest getVisibleRequest(Long id, User actor) {
        BloodRequest request = requests.findDetailedById(id).orElseThrow(() -> new IllegalArgumentException("Request not found."));
        if (actor == null || actor.getStatus() != UserStatus.ACTIVE ||
                !(actor.getRole() == Role.ROLE_USER && request.getRequester().getId().equals(actor.getId()) ||
                  actor.getRole() == Role.ROLE_HOSPITAL_ADMIN && request.getHospital().getId().equals(actor.getHospitalId())))
            throw new AccessDeniedException("Request is private to its requester and hospital.");
        return request;
    }
    @Transactional(readOnly = true)
    public List<RequestEvent> getTimeline(Long id, User actor) {
        getVisibleRequest(id, actor); return events.findByRequestIdOrderByIdAsc(id);
    }
    private BloodRequest finish(BloodRequest request, User actor, String action, String reason) {
        request = requests.saveAndFlush(request); record(request, actor, action, reason);
        BloodRequest snapshot = new BloodRequest(); snapshot.setId(request.getId()); snapshot.setStatus(request.getStatus());
        User recipient = new User(); recipient.setEmail(request.getRequester().getEmail()); snapshot.setRequester(recipient);
        afterCommit(() -> {
            try { notifications.notifyRequesterOfStatusChange(snapshot); }
            catch (RuntimeException ex) { log.warn("Request notification dispatch failed for requestId={}; website status remains available", snapshot.getId()); }
        });
        return request;
    }
    private void record(BloodRequest request, User actor, String action, String reason) {
        RequestEvent event = new RequestEvent(); event.setRequest(request); event.setActor(actor);
        event.setStatus(request.getStatus()); event.setAction(action); event.setReason(reason); event = events.saveAndFlush(event);
        if (outbox != null) outbox.enqueue(request.getRequester().getId(), "request:"+event.getId(), NotificationOutboxService.Kind.REQUEST,
                request.getId(),request.getStatus().name(),request.getHospital().getContactPhone());
    }
    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { action.run(); } catch (RuntimeException ex) { log.warn("Post-commit request dispatch failed"); }
            }
        });
    }
    private boolean syntheticEvidence(boolean requested) {
        if (requested && !syntheticEvidenceEnabled) throw new IllegalArgumentException("Synthetic evidence testing is disabled. Real medical uploads are blocked pending hospital policy agreement.");
        return requested;
    }
    private void requireUser(User user) {
        if (user == null || user.getId() == null || user.getRole() != Role.ROLE_USER || user.getStatus() != UserStatus.ACTIVE)
            throw new AccessDeniedException("An active user account is required.");
    }
    private void requireActive(Hospital hospital) {
        if (hospital.getStatus() != HospitalStatus.ACTIVE) throw new IllegalArgumentException("Selected hospital is not accepting new requests or decisions.");
    }
    private String text(String value, int max) {
        if (value == null || value.isBlank() || value.trim().length() > max) throw new IllegalArgumentException("Enter a reason or required detail of up to " + max + " characters.");
        return value.trim();
    }
    private void pending(BloodRequest request) {
        if (request.getStatus() != RequestStatus.PENDING) throw new IllegalArgumentException("Only requests awaiting review can be approved.");
    }
    private void reviewable(BloodRequest request) {
        if (request.getStatus() != RequestStatus.PENDING && request.getStatus() != RequestStatus.INFORMATION_REQUESTED)
            throw new IllegalArgumentException("Only requests awaiting review or information can be reviewed.");
    }
    private void ongoing(BloodRequest request) {
        if (request.getStatus() != RequestStatus.PENDING && request.getStatus() != RequestStatus.INFORMATION_REQUESTED && request.getStatus() != RequestStatus.APPROVED)
            throw new IllegalArgumentException("This request is already closed.");
    }
    @Transactional(readOnly = true)
    public List<HospitalRepository.Destination> applicationDestinations() {
        return hospitals.applicationDestinations();
    }

    @Transactional(readOnly = true) public List<BloodRequest> getUserRequests(User user) { requireUser(user); return requests.findByRequesterWithHospitalOrderByRequestedAtDesc(user); }
    @Transactional(readOnly = true) public List<BloodRequest> getRequestsForHospital(Hospital hospital) {
        return requests.findByHospitalWithDetailsOrderByRequestedAtDesc(hospital, org.springframework.data.domain.PageRequest.of(0, 100)).getContent();
    }
    @Transactional(readOnly = true) public List<BloodRequest> getRequestsForHospital(Hospital hospital, RequestStatus status) {
        return status == null ? getRequestsForHospital(hospital) : requests.findByHospitalAndStatusWithDetailsOrderByRequestedAtDesc(hospital, status);
    }
}
