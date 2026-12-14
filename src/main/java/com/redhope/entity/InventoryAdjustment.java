package com.redhope.entity;

import com.redhope.enums.BloodType;
import jakarta.persistence.*;

@Entity
@Table(name = "inventory_adjustments")
public class InventoryAdjustment extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "hospital_id", nullable = false)
    private Hospital hospital;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "actor_id", nullable = false)
    private User actor;
    @Enumerated(EnumType.STRING) @Column(name = "blood_type", nullable = false, length = 20)
    private BloodType bloodType;
    @Column(name = "previous_units", nullable = false) private int previousUnits;
    @Column(name = "new_units", nullable = false) private int newUnits;
    @Column(nullable = false, length = 500) private String reason;
    public Hospital getHospital() { return hospital; }
    public void setHospital(Hospital value) { hospital = value; }
    public User getActor() { return actor; }
    public void setActor(User value) { actor = value; }
    public BloodType getBloodType() { return bloodType; }
    public void setBloodType(BloodType value) { bloodType = value; }
    public int getPreviousUnits() { return previousUnits; }
    public void setPreviousUnits(int value) { previousUnits = value; }
    public int getNewUnits() { return newUnits; }
    public void setNewUnits(int value) { newUnits = value; }
    public String getReason() { return reason; }
    public void setReason(String value) { reason = value; }
}
