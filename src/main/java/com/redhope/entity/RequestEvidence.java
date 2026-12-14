package com.redhope.entity;

import jakarta.persistence.*;

/** Private synthetic fixture. Never serialize this entity or include its bytes in logs. */
@Entity
@Table(name = "request_evidence")
public class RequestEvidence extends BaseEntity {
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "request_id", nullable = false, unique = true)
    private BloodRequest request;
    @Lob
    @Column(name = "content", nullable = false, columnDefinition = "BLOB")
    private byte[] content;

    public BloodRequest getRequest() { return request; }
    public void setRequest(BloodRequest request) { this.request = request; }
    public byte[] getContent() { return content.clone(); }
    public void setContent(byte[] content) { this.content = content.clone(); }
}
