package com.redhope.service;

import com.redhope.entity.*;
import org.springframework.stereotype.Service;

/** Compatibility facade. Request/donation outbox rows are created in their source transactions. */
@Service
public class NotificationService {
    public void notifyRequesterOfStatusChange(BloodRequest request) { /* already queued atomically */ }
    public void notifyDonorOfStatusChange(BloodDonation donation, Hospital hospital) { /* already queued atomically */ }

}
