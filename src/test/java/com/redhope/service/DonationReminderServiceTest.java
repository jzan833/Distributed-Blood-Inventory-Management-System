package com.redhope.service;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.mockito.Mockito.*;

class DonationReminderServiceTest {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    NotificationOutboxService outbox = mock(NotificationOutboxService.class);

    @Test void disabledRequiresNoDatabase() {
        new DonationReminderService(jdbc,outbox,false).poll();
        verifyNoInteractions(jdbc,outbox);
    }

    @Test void calendarMonthBoundaryUsesStablePerDonationKey() {
        var service = new DonationReminderService(jdbc,outbox,true);
        var donor = new DonationReminderService.Candidate(7,LocalDate.of(2025,10,31));
        var due = LocalDate.of(2026,2,28);
        service.remind(donor,due.minusDays(1));
        service.remind(new DonationReminderService.Candidate(7,null),due);
        verifyNoInteractions(outbox);
        service.remind(donor,due);
        service.remind(donor,due.plusDays(1));
        verify(outbox,times(2)).enqueue(7,"donation-reminder:2025-10-31",
                NotificationOutboxService.Kind.REMINDER,7,"REMINDER",null);
    }

    @Test void urgentConsentAloneCannotQueueReminder() {
        when(jdbc.queryForList(anyString(),eq(7L))).thenReturn(List.of(
                java.util.Map.of("status","ACTIVE","role_id","ROLE_USER")));
        var real = spy(new NotificationOutboxService(jdbc));
        doReturn(new NotificationOutboxService.Preferences(true,false,"en")).when(real).preferencesFor(7L);
        real.enqueue(7,"donation-reminder:2025-10-31",NotificationOutboxService.Kind.REMINDER,7,"REMINDER",null);
        verify(real).preferencesFor(7L);
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
}
