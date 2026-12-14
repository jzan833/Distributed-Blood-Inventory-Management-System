package com.redhope.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class BloodRequestDTO {

    @NotNull(message = "Please select a hospital")
    private Long hospitalId;

    @NotBlank(message = "Please select a blood type")
    private String bloodType;

    @NotBlank(message = "Please select an urgency level")
    private String urgency;

    @NotBlank(message = "Medical reason is required")
    @Size(max = 2000, message = "Reason must not exceed 2000 characters")
    private String medicalReason;

    @Size(max = 100, message = "Doctor referral number must not exceed 100 characters")
    private String doctorReferralNumber;
    @Size(max = 150)
    private String departmentOrOrganizationName;
    @Size(max = 30)
    @jakarta.validation.constraints.Pattern(regexp="[+0-9() .-]*", message="Enter a valid department phone")
    private String departmentContactPhone;
    public String getDepartmentOrOrganizationName() { return departmentOrOrganizationName; }
    public void setDepartmentOrOrganizationName(String value) { departmentOrOrganizationName = value; }
    public String getDepartmentContactPhone() { return departmentContactPhone; }
    public void setDepartmentContactPhone(String value) { departmentContactPhone = value; }


    @NotNull @jakarta.validation.constraints.Min(1)
    private Integer quantity;
    @NotBlank @Size(max = 100) private String region;
    @NotNull @jakarta.validation.constraints.FutureOrPresent
    @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
    private java.time.LocalDate neededDate;
    @NotBlank @Size(max = 30) private String contactPhone;
    @NotNull private Boolean forSelf = true;
    private boolean syntheticEvidence;
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer value) { quantity = value; }
    public String getRegion() { return region; }
    public void setRegion(String value) { region = value; }
    public java.time.LocalDate getNeededDate() { return neededDate; }
    public void setNeededDate(java.time.LocalDate value) { neededDate = value; }
    public String getContactPhone() { return contactPhone; }
    public void setContactPhone(String value) { contactPhone = value; }
    public Boolean getForSelf() { return forSelf; }
    public void setForSelf(Boolean value) { forSelf = value; }
    public boolean isSyntheticEvidence() { return syntheticEvidence; }
    public void setSyntheticEvidence(boolean value) { syntheticEvidence = value; }

    public Long getHospitalId() {
        return hospitalId;
    }

    public void setHospitalId(Long hospitalId) {
        this.hospitalId = hospitalId;
    }

    public String getBloodType() {
        return bloodType;
    }

    public void setBloodType(String bloodType) {
        this.bloodType = bloodType;
    }

    public String getUrgency() {
        return urgency;
    }

    public void setUrgency(String urgency) {
        this.urgency = urgency;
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
}
