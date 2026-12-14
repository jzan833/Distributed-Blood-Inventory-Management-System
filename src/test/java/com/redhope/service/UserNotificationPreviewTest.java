package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UserNotificationPreviewTest {
    User actor() {var u=new User();u.setId(12L);u.setStatus(UserStatus.ACTIVE);u.setRole(Role.ROLE_USER);return u;}
    @Test void countIsOwnerScopedAndNotLimitedToInboxOrPreviewWindow() {
        var jdbc=mock(JdbcTemplate.class);var u=actor();var service=new NotificationOutboxService(jdbc);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND status='ACTIVE' AND role_id=?",Integer.class,12L,"ROLE_USER")).thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE recipient_id=? AND read_at IS NULL",Long.class,12L)).thenReturn(127L);
        assertEquals(127,service.unreadCount(u));
        service.preview(u);
        verify(jdbc).query(eq("SELECT * FROM notifications WHERE recipient_id=? ORDER BY id DESC LIMIT 5"),any(RowMapper.class),eq(12L));
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
    @Test void revokedOrInactiveActorCannotReadCountOrPreview() {
        var jdbc=mock(JdbcTemplate.class);var service=new NotificationOutboxService(jdbc);var u=actor();
        when(jdbc.queryForObject(anyString(),eq(Integer.class),eq(12L),eq("ROLE_USER"))).thenReturn(0);
        assertThrows(AccessDeniedException.class,()->service.unreadCount(u));
        assertThrows(AccessDeniedException.class,()->service.preview(u));
        clearInvocations(jdbc);u.setStatus(UserStatus.BANNED);
        assertThrows(AccessDeniedException.class,()->service.preview(u));verifyNoInteractions(jdbc);
    }
}
