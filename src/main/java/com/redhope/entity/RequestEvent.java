package com.redhope.entity;

import com.redhope.enums.RequestStatus;
import jakarta.persistence.*;

/** Private request timeline: never rendered in super-admin views or emails. */
@Entity
@Table(name = "request_events")
public class RequestEvent extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "request_id", nullable = false)
    private BloodRequest request;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "actor_id", nullable = false)
    private User actor;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) private RequestStatus status;
    @Column(nullable = false, length = 40) private String action;
    @Column(nullable = false, length = 2000) private String reason;
    public BloodRequest getRequest() { return request; }
    public void setRequest(BloodRequest value) { request = value; }
    public User getActor() { return actor; }
    public void setActor(User value) { actor = value; }
    public RequestStatus getStatus() { return status; }
    public void setStatus(RequestStatus value) { status = value; }
    public String getAction() { return action; }
    public void setAction(String value) { action = value; }
    public String getReason() { return reason; }
    public void setReason(String value) { reason = value; }
}
