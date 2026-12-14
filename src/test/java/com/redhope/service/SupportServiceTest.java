package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SupportServiceTest {
    final JdbcTemplate db = mock(JdbcTemplate.class);
    final NotificationOutboxService queue = mock(NotificationOutboxService.class);
    final SupportService support = new SupportService(db,queue);

    User actor(Role role) {
        User user = new User();
        user.setId(2L);
        user.setRole(role);
        user.setHospitalId(5L);
        user.setStatus(UserStatus.ACTIVE);
        return user;
    }

    @Test void onlyOwnerMayFollowOrRead() {
        when(db.queryForList(anyString(),eq(7L))).thenReturn(List.of(Map.of("owner_id",3L)));
        for (Role role : List.of(Role.ROLE_USER, Role.ROLE_HOSPITAL_ADMIN)) {
            User other = actor(role);
            assertThrows(AccessDeniedException.class, () -> support.conversation(other,7));
            assertThrows(AccessDeniedException.class, () -> support.followUp(other,7,SupportService.FollowUp.NEED_HELP));
            assertThrows(AccessDeniedException.class, () -> support.reply(other,7,"reply"));
            assertThrows(AccessDeniedException.class, () -> support.responseTicket(other,8));
        }
        verifyNoInteractions(queue);
    }

    @Test void administratorReplyUsesStoredOwnerAndNewMessageId() {
        User admin = actor(Role.ROLE_SUPER_ADMIN);
        when(db.queryForList(contains("FOR UPDATE"),eq(7L))).thenReturn(List.of(Map.of("owner_id",3L,"topic","ACCOUNT")));
        when(db.queryForObject("SELECT LAST_INSERT_ID()",Long.class)).thenReturn(19L);
        assertThrows(IllegalArgumentException.class, () -> support.reply(admin,7," "));
        support.reply(admin,7,"private reply");
        verify(queue).supportResponse(19,3);
        verify(db).update(contains("admin_activity"),eq(2L),eq("SUPPORT_REPLY"),eq(7L),eq("ACCOUNT"),any());
        admin.setStatus(UserStatus.BANNED);
        assertThrows(AccessDeniedException.class, () -> support.reply(admin,7,"reply"));
        verifyNoMoreInteractions(queue);
    }
}
