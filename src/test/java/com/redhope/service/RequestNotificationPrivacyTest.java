package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.redhope.enums.RequestStatus;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class RequestNotificationPrivacyTest {
    @Test void requestEmailsUseActualStatusLinkAndOnlyStructuredData() {
        var templates=mock(EmailTemplateService.class);
        when(templates.render(eq("email/notification"),anyMap())).thenReturn("<p>Generic update</p>");
        var renderer=new NotificationEmailRenderer(templates,"http://127.0.0.1:18081");
        for(var status:RequestStatus.values()) {
            var item=new NotificationOutboxService.Item(1,NotificationOutboxService.Kind.REQUEST,7,status.name(),"5550100","en",LocalDateTime.now(),null,"PENDING");
            var email=renderer.render(item);
            assertTrue(email.text().contains(status.name().replace('_',' ')));
            assertTrue(email.text().contains("/user/requests/7"));
            assertFalse(email.text().contains("PRIVATE_MEDICAL_REASON"));
            assertTrue(email.text().contains("5550100"));
        }
    }
}