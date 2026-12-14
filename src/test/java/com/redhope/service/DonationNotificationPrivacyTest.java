package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.redhope.enums.*;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class DonationNotificationPrivacyTest {
    @Test void everyStatusAndCheckUsesPrivateLinkAndNoClinicalReason() {
        var templates=mock(EmailTemplateService.class);
        when(templates.render(eq("email/notification"),anyMap())).thenReturn("<p>Generic update</p>");
        var renderer=new NotificationEmailRenderer(templates,"http://127.0.0.1:18081");
        for(var status:DonationStatus.values()) for(var check:DonationCheckResult.values()) {
            var item=new NotificationOutboxService.Item(1,NotificationOutboxService.Kind.DONATION,4,status.name()+":"+check.name(),null,"en",LocalDateTime.now(),null,"PENDING");
            var email=renderer.render(item);
            assertTrue(email.text().contains("/user/donations/4"));
            assertTrue(email.text().contains(check.name().replace('_',' ')));
            assertFalse(email.text().contains("PRIVATE_MEDICAL_REASON"));
            assertTrue(email.text().contains("Hospital staff determine medical eligibility"));
        }
    }
}