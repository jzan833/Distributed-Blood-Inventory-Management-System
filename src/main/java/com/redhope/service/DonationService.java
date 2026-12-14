package com.redhope.service;

import com.redhope.dto.request.DonationDTO;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@Transactional
public class DonationService {
    private NotificationOutboxService outbox;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;
    private final BloodDonationRepository donations;
    private final HospitalRepository hospitals;
    private final UserRepository users;
    private final BloodInventoryRepository inventory;
    private final NotificationService notifications;
    private final DonationEventRepository events;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DonationService.class);

    @org.springframework.beans.factory.annotation.Autowired
    public DonationService(BloodDonationRepository donations, HospitalRepository hospitals, UserRepository users,
            BloodInventoryRepository inventory, NotificationService notifications, DonationEventRepository events, NotificationOutboxService outbox) {
        this(donations,hospitals,users,inventory,notifications,events); this.outbox=outbox;
    }

    public DonationService(BloodDonationRepository donations, HospitalRepository hospitals, UserRepository users,
            BloodInventoryRepository inventory, NotificationService notifications, DonationEventRepository events) {
        this.donations = donations; this.hospitals = hospitals; this.users = users;
        this.inventory = inventory; this.notifications = notifications; this.events = events;
    }
    public boolean isEligibleToDonate(User user) {
        return user.getLastDonationDate() == null || !LocalDate.now().isBefore(user.getLastDonationDate().plusDays(90));
    }
    public long getDaysUntilEligible(User user) {
        return isEligibleToDonate(user) ? 0 : ChronoUnit.DAYS.between(LocalDate.now(), user.getLastDonationDate().plusDays(90));
    }
    @Transactional(readOnly = true)
    public List<BloodDonation> getUserDonations(User user) {
        requireUser(user); return donations.findByDonorWithHospitalOrderByRequestedAtDesc(user);
    }
    public BloodDonation submitDirectoryDonation(DonationDTO dto, User actor) {
        validateApplication(dto, actor);
        Hospital destination = hospitals.lockDestination(dto.getHospitalId())
                .orElseThrow(() -> new IllegalArgumentException("Choose a hospital from the current directory."));
        return createAppointment(dto, actor, destination);
    }

    public BloodDonation createDonation(DonationDTO dto, User actor) {
        validateApplication(dto, actor);
        Hospital hospital = hospitals.findLockedById(dto.getHospitalId()).orElseThrow(() -> new IllegalArgumentException("Hospital not found."));
        active(hospital);
        return createAppointment(dto, actor, hospital);
    }

    private void validateApplication(DonationDTO dto, User actor) {
        requireUser(actor);
        if (!Boolean.TRUE.equals(dto.getHealthChecklistPassed())) throw new IllegalArgumentException("Confirm all donation checklist items.");
        requireEligible(actor);
    }

    private BloodDonation createAppointment(DonationDTO dto, User actor, Hospital hospital) {
        User donor = users.findLockedById(actor.getId()).orElseThrow(() -> new AccessDeniedException("Account unavailable."));
        refreshLocked(donor);
        requireUser(donor); requireEligible(donor);
        appointment(dto.getPreferredDate(), dto.getPreferredTime(), true);
        BloodDonation d = new BloodDonation(); d.setDonor(donor); d.setHospital(hospital);
        d.setPreferredDate(dto.getPreferredDate()); d.setPreferredTime(dto.getPreferredTime()); d.setHealthChecklistPassed(true);
        return finish(d, donor, "SUBMITTED", "Appointment submitted for hospital review; not medical clearance.");
    }
    public BloodDonation approveDonation(Long id, Hospital hospital, User actor, String reason) {
        var d = hospitalDonation(id, hospital, actor); status(d, DonationStatus.PENDING);
        appointment(d.getPreferredDate(), d.getPreferredTime(), false); requireEligible(d.getDonor());
        d.setStatus(DonationStatus.APPROVED); return finish(d, actor, "APPROVED", text(reason));
    }
    public BloodDonation rejectDonation(Long id, Hospital hospital, User actor, String reason) {
        var d = hospitalDonation(id, hospital, actor); reviewable(d);
        d.setRejectionReason(text(reason)); d.setStatus(DonationStatus.REJECTED); clearProposal(d);
        return finish(d, actor, "REJECTED", reason.trim());
    }
    public BloodDonation requestInformation(Long id, Hospital hospital, User actor, String reason) {
        var d = hospitalDonation(id, hospital, actor); reviewable(d); clearProposal(d);
        d.setStatus(DonationStatus.INFORMATION_REQUESTED); return finish(d, actor, "INFORMATION_REQUESTED", text(reason));
    }
    public BloodDonation respond(Long id, User actor, String reason) {
        var d = userDonation(id, actor); status(d, DonationStatus.INFORMATION_REQUESTED);
        d.setStatus(DonationStatus.PENDING); return finish(d, actor, "INFORMATION_SUPPLIED", text(reason));
    }
    public BloodDonation reschedule(Long id, User actor, LocalDate date, LocalTime time, String reason) {
        var d = userDonation(id, actor); ongoing(d); active(d.getHospital()); appointment(date, time, true); requireEligible(d.getDonor());
        d.setPreferredDate(date); d.setPreferredTime(time); clearProposal(d); d.setStatus(DonationStatus.PENDING);
        return finish(d, actor, "RESCHEDULE_REQUESTED", text(reason));
    }
    public BloodDonation proposeAlternative(Long id, Hospital hospital, User actor, LocalDate date, LocalTime time, String reason) {
        var d = hospitalDonation(id, hospital, actor); ongoing(d); appointment(date, time, true);
        d.setProposedDate(date); d.setProposedTime(time); d.setStatus(DonationStatus.ALTERNATIVE_PROPOSED);
        return finish(d, actor, "ALTERNATIVE_PROPOSED", text(reason));
    }
    public BloodDonation acceptAlternative(Long id, User actor, String reason) {
        var d = userDonation(id, actor); status(d, DonationStatus.ALTERNATIVE_PROPOSED); active(d.getHospital());
        appointment(d.getProposedDate(), d.getProposedTime(), false); requireEligible(d.getDonor());
        d.setPreferredDate(d.getProposedDate()); d.setPreferredTime(d.getProposedTime()); clearProposal(d);
        d.setStatus(DonationStatus.APPROVED); return finish(d, actor, "ALTERNATIVE_ACCEPTED", text(reason));
    }
    public BloodDonation declineAlternative(Long id, User actor, String reason) {
        var d = userDonation(id, actor); status(d, DonationStatus.ALTERNATIVE_PROPOSED); clearProposal(d);
        d.setStatus(DonationStatus.PENDING); return finish(d, actor, "ALTERNATIVE_DECLINED", text(reason));
    }
    public BloodDonation cancelByDonor(Long id, User actor, String reason) {
        var d = userDonation(id, actor); ongoing(d); clearProposal(d); d.setStatus(DonationStatus.CANCELLED);
        return finish(d, actor, "DONOR_CANCELLED", text(reason));
    }
    public BloodDonation cancelDonation(Long id, Hospital hospital, User actor, String reason) {
        var d = hospitalDonation(id, hospital, actor); ongoing(d); clearProposal(d); d.setStatus(DonationStatus.CANCELLED);
        return finish(d, actor, "HOSPITAL_CANCELLED", text(reason));
    }
    public BloodDonation completeDonation(Long id, Hospital hospital, User actor, BloodType collectedType, String reason) {
        var d = hospitalDonation(id, hospital, actor); status(d, DonationStatus.APPROVED);
        if (collectedType == null || d.getPreferredDate().isAfter(LocalDate.now()))
            throw new IllegalArgumentException("Confirm the collected blood type and record the visit on or after its appointment date.");
        requireEligible(d.getDonor());
        d.setCollectedBloodType(collectedType); d.setCompletedAt(LocalDateTime.now());
        d.setCheckResult(DonationCheckResult.AWAITING); d.setStatus(DonationStatus.COMPLETED);
        d.getDonor().setLastDonationDate(LocalDate.now()); users.saveAndFlush(d.getDonor());
        return finish(d, actor, "VISIT_COMPLETED", text(reason));
    }
    public BloodDonation checkDonation(Long id, Hospital hospital, User actor, boolean usable, String reason) {
        var d = hospitalDonation(id, hospital, actor); status(d, DonationStatus.COMPLETED);
        if (d.getCheckResult() != DonationCheckResult.AWAITING || d.getCompletedAt() == null || d.getCollectedBloodType() == null)
            throw new IllegalArgumentException("Only a recorded donation awaiting its first usability check can be checked. Reconcile legacy records separately.");
        text(reason);
        if (usable) {
            var stock = inventory.findLockedStock(d.getHospital(), d.getCollectedBloodType())
                    .orElseThrow(() -> new IllegalArgumentException("Inventory row missing. Initialize it before recording a usable check."));
            stock.setUnitsAvailable(Math.addExact(stock.getUnitsAvailable(), 1)); stock.setConfirmedAt(null);
            inventory.saveAndFlush(stock);
        }
        d.setCheckResult(usable ? DonationCheckResult.PASSED : DonationCheckResult.FAILED); d.setCheckedAt(LocalDateTime.now());
        // Detailed medical test findings are not collected or sent to the donor timeline/email.
        return finish(d, actor, usable ? "USABILITY_PASSED" : "USABILITY_FAILED",
                usable ? "Hospital confirmed usable blood; one unit added." : "Hospital check did not pass. Contact the hospital for guidance.");
    }
    @Transactional(readOnly = true)
    public BloodDonation getVisibleDonation(Long id, User actor) {
        var d = donations.findDetailedById(id).orElseThrow(() -> new IllegalArgumentException("Appointment not found."));
        if (actor == null || actor.getStatus() != UserStatus.ACTIVE ||
                !(actor.getRole() == Role.ROLE_USER && d.getDonor().getId().equals(actor.getId()) ||
                  actor.getRole() == Role.ROLE_HOSPITAL_ADMIN && d.getHospital().getId().equals(actor.getHospitalId())))
            throw new AccessDeniedException("Appointment is private to its donor and hospital.");
        return d;
    }
    @Transactional(readOnly = true)
    public List<DonationEvent> getTimeline(Long id, User actor) {
        getVisibleDonation(id, actor); return events.findByDonationIdOrderByIdAsc(id);
    }
    private BloodDonation locked(Long id, User actor) {
        var owner = donations.findOwnership(id).orElseThrow(() -> new IllegalArgumentException("Appointment not found."));
        if (actor == null || actor.getStatus() != UserStatus.ACTIVE ||
                !(actor.getRole() == Role.ROLE_USER && owner.getDonorId().equals(actor.getId()) ||
                  actor.getRole() == Role.ROLE_HOSPITAL_ADMIN && owner.getHospitalId().equals(actor.getHospitalId())))
            throw new AccessDeniedException("Appointment is private to its donor and hospital.");
        // Scalar ownership query avoids loading stale managed entities before locks.
        Hospital hospital = hospitals.findLockedById(owner.getHospitalId()).orElseThrow(() -> new IllegalArgumentException("Hospital not found."));
        refreshLocked(hospital);
        User donor = users.findLockedById(owner.getDonorId()).orElseThrow(() -> new AccessDeniedException("Donor unavailable."));
        refreshLocked(donor);
        var d = donations.findLockedById(id).orElseThrow(() -> new IllegalArgumentException("Appointment not found."));
        refreshLocked(d);
        d.setHospital(hospital); d.setDonor(donor); return d;
    }
    private BloodDonation hospitalDonation(Long id, Hospital hospital, User actor) {
        if (hospital == null || actor == null || actor.getRole() != Role.ROLE_HOSPITAL_ADMIN ||
                actor.getStatus() != UserStatus.ACTIVE || !hospital.getId().equals(actor.getHospitalId()))
            throw new AccessDeniedException("Assigned active hospital admin required.");
        var d = locked(id, actor);
        if (!d.getHospital().getId().equals(hospital.getId())) throw new AccessDeniedException("Wrong hospital.");
        active(d.getHospital()); return d;
    }
    private BloodDonation userDonation(Long id, User actor) { requireUser(actor); return locked(id, actor); }
    private BloodDonation finish(BloodDonation d, User actor, String action, String reason) {
        d = donations.saveAndFlush(d);
        DonationEvent event = new DonationEvent(); event.setDonation(d); event.setActor(actor);
        event.setStatus(d.getStatus()); event.setAction(action); event.setReason(reason); event = events.saveAndFlush(event);
        if (outbox != null) outbox.enqueue(d.getDonor().getId(), "donation:"+event.getId(), NotificationOutboxService.Kind.DONATION,
                d.getId(),d.getStatus().name()+":"+d.getCheckResult().name(),d.getHospital().getContactPhone());
        BloodDonation snapshot = new BloodDonation(); snapshot.setId(d.getId()); snapshot.setStatus(d.getStatus()); snapshot.setCheckResult(d.getCheckResult());
        User donor = new User(); donor.setEmail(d.getDonor().getEmail()); snapshot.setDonor(donor);
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    try { notifications.notifyDonorOfStatusChange(snapshot, null); }
                    catch (RuntimeException ex) { log.warn("Donation notification dispatch failed for donationId={}; website status remains available", snapshot.getId()); }
                }
            });
        return d;
    }
    private void requireUser(User u) {
        if (u == null || u.getId() == null || u.getRole() != Role.ROLE_USER || u.getStatus() != UserStatus.ACTIVE)
            throw new AccessDeniedException("Active donor account required.");
    }
    private void requireEligible(User u) {
        if (!isEligibleToDonate(u)) throw new IllegalArgumentException("The existing 90-day donation interval has not ended. This rule is not medical clearance.");
    }
    private void active(Hospital h) {
        if (h.getStatus() != HospitalStatus.ACTIVE) throw new IllegalArgumentException("Hospital is suspended; viewing and donor cancellation remain available.");
    }
    private void appointment(LocalDate date, LocalTime time, boolean futureDay) {
        if (date == null || time == null || (futureDay ? !date.isAfter(LocalDate.now()) : !LocalDateTime.of(date, time).isAfter(LocalDateTime.now())))
            throw new IllegalArgumentException("Select a future appointment date and time (new submissions/reschedules must be tomorrow or later).");
    }
    private String text(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 2000) throw new IllegalArgumentException("Enter a reason or response of up to 2000 characters.");
        return value.trim();
    }
    private void status(BloodDonation d, DonationStatus status) {
        if (d.getStatus() != status) throw new IllegalArgumentException("Action is not valid for the current appointment status.");
    }
    private void ongoing(BloodDonation d) {
        if (d.getStatus() == DonationStatus.COMPLETED || d.getStatus() == DonationStatus.CANCELLED || d.getStatus() == DonationStatus.REJECTED)
            throw new IllegalArgumentException("This appointment is closed.");
    }
    private void reviewable(BloodDonation d) { ongoing(d); if (d.getStatus() == DonationStatus.APPROVED) throw new IllegalArgumentException("Appointment already approved."); }
    private void clearProposal(BloodDonation d) { d.setProposedDate(null); d.setProposedTime(null); }
    private void refreshLocked(Object row) {
        // A controller or earlier query may already have loaded this entity before waiting for the lock.
        if (entityManager != null) entityManager.refresh(row, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
    }
}
