package com.redhope.entity;
import java.time.LocalDateTime;

import com.redhope.enums.BloodType;
import com.redhope.enums.RequestStatus;
import com.redhope.enums.Urgency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Represents a blood request submitted by a user to a specific hospital.
 */
@Entity
@Table(name = "blood_requests")
public class BloodRequest extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requester_id", nullable = false)
    private User requester;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "hospital_id", nullable = false)
    private Hospital hospital;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "blood_type", nullable = false, length = 20)
    private BloodType bloodType;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "urgency", nullable = false, length = 20)
    private Urgency urgency = Urgency.NORMAL;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private RequestStatus status = RequestStatus.PENDING;

    @NotBlank
    @Size(max = 2000)
    @Column(name = "medical_reason", nullable = false, length = 2000)
    private String medicalReason;

    @Column(name = "doctor_referral_number", length = 100)
    private String doctorReferralNumber;
    @Column(name = "department_organization_name", length = 150)
    private String departmentOrOrganizationName;
    @Column(name = "department_contact_phone", length = 30)
    private String departmentContactPhone;
    public String getDepartmentOrOrganizationName() { return departmentOrOrganizationName; }
    public void setDepartmentOrOrganizationName(String value) { departmentOrOrganizationName = value; }
    public String getDepartmentContactPhone() { return departmentContactPhone; }
    public void setDepartmentContactPhone(String value) { departmentContactPhone = value; }


    @Column(name = "rejection_reason", length = 1000)
    private String rejectionReason;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private LocalDateTime requestedAt = LocalDateTime.now();

    @Column(nullable = false) private int quantity = 1;
    @Column(length = 100) private String region;
    @Column(name = "needed_date") private java.time.LocalDate neededDate;
    @Column(name = "contact_phone", length = 30) private String contactPhone;
    @Column(name = "for_self", nullable = false) private boolean forSelf = true;
    @Column(name = "synthetic_evidence", nullable = false) private boolean syntheticEvidence;
    @Column(name = "evidence_required", nullable = false) private boolean evidenceRequired;
    @Column(name = "reserved_quantity", nullable = false) private int reservedQuantity;
    @Column(name = "cancellation_requested", nullable = false) private boolean cancellationRequested;

    public int getQuantity() { return quantity; }
    public void setQuantity(int value) { quantity = value; }
    public String getRegion() { return region; }
    public void setRegion(String value) { region = value; }
    public java.time.LocalDate getNeededDate() { return neededDate; }
    public void setNeededDate(java.time.LocalDate value) { neededDate = value; }
    public String getContactPhone() { return contactPhone; }
    public void setContactPhone(String value) { contactPhone = value; }
    public boolean isForSelf() { return forSelf; }
    public void setForSelf(boolean value) { forSelf = value; }
    public boolean isSyntheticEvidence() { return syntheticEvidence; }
    public void setSyntheticEvidence(boolean value) { syntheticEvidence = value; }
    public boolean isEvidenceRequired() { return evidenceRequired; }
    public void setEvidenceRequired(boolean value) { evidenceRequired = value; }
    public int getReservedQuantity() { return reservedQuantity; }
    public void setReservedQuantity(int value) { reservedQuantity = value; }
    public boolean isCancellationRequested() { return cancellationRequested; }
    public void setCancellationRequested(boolean value) { cancellationRequested = value; }

    @PrePersist
    protected void onCreate() {
        super.onCreate();
        this.requestedAt = LocalDateTime.now();
    }

    // Getters and Setters

    public User getRequester() {
        return requester;
    }

    public void setRequester(User requester) {
        this.requester = requester;
    }

    public Hospital getHospital() {
        return hospital;
    }

    public void setHospital(Hospital hospital) {
        this.hospital = hospital;
    }

    public BloodType getBloodType() {
        return bloodType;
    }

    public void setBloodType(BloodType bloodType) {
        this.bloodType = bloodType;
    }

    public Urgency getUrgency() {
        return urgency;
    }

    public void setUrgency(Urgency urgency) {
        this.urgency = urgency;
    }

    public RequestStatus getStatus() {
        return status;
    }

    public void setStatus(RequestStatus status) {
        this.status = status;
    }

    public String getMedicalReason() {
        return medicalReason;
    }

    public void setMedicalReason(String medicalReason) {
        this.medicalReason = medicalReason;
    }

    public String getDoctorReferralNumber() {
        return doctorReferralNumber;
    }

    public void setDoctorReferralNumber(String doctorReferralNumber) {
        this.doctorReferralNumber = doctorReferralNumber;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public void setRejectionReason(String rejectionReason) {
        this.rejectionReason = rejectionReason;
    }

    public LocalDateTime getRequestedAt() {
        return requestedAt;
    }

    public void setRequestedAt(LocalDateTime requestedAt) {
        this.requestedAt = requestedAt;
    }
}
