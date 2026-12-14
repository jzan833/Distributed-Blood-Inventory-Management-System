package com.redhope.entity;

import com.redhope.enums.DonationStatus;
import jakarta.persistence.*;

@Entity @Table(name = "donation_events")
public class DonationEvent extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "donation_id", nullable = false)
    private BloodDonation donation;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "actor_id", nullable = false)
    private User actor;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) private DonationStatus status;
    @Column(nullable = false, length = 40) private String action;
    @Column(nullable = false, length = 2000) private String reason;
    public BloodDonation getDonation() { return donation; }
    public void setDonation(BloodDonation value) { donation = value; }
    public User getActor() { return actor; }
    public void setActor(User value) { actor = value; }
    public DonationStatus getStatus() { return status; }
    public void setStatus(DonationStatus value) { status = value; }
    public String getAction() { return action; }
    public void setAction(String value) { action = value; }
    public String getReason() { return reason; }
    public void setReason(String value) { reason = value; }
}
