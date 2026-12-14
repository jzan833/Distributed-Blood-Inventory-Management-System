package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserStatusManagementTest {
    @Test void soleSuperAdminCannotBeBannedButUsersAndHospitalAdminsCanBeManaged() {
        var users = mock(UserRepository.class);
        var service = new UserService(users, mock(PasswordEncoder.class));
        var superAdmin = new User(); superAdmin.setRole(Role.ROLE_SUPER_ADMIN);
        when(users.findById(1L)).thenReturn(Optional.of(superAdmin));
        assertThrows(IllegalArgumentException.class, () -> service.banUser(1L));
        assertEquals(UserStatus.ACTIVE, superAdmin.getStatus()); verify(users, never()).save(superAdmin);
        for (Role role : new Role[]{Role.ROLE_USER, Role.ROLE_HOSPITAL_ADMIN}) {
            var account = new User(); account.setRole(role);
            when(users.findById(2L)).thenReturn(Optional.of(account)); when(users.save(account)).thenReturn(account);
            assertEquals(UserStatus.BANNED, service.banUser(2L).getStatus());
            assertEquals(UserStatus.ACTIVE, service.unbanUser(2L).getStatus());
        }
    }
}
