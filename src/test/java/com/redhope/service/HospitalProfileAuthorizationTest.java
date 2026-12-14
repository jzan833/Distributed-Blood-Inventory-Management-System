package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;

class HospitalProfileAuthorizationTest {
    @Test void onlyActiveSuperAdminCanChangeHospitalStatus() {
        var hospitals = mock(HospitalRepository.class);
        var service = new HospitalService(hospitals, mock(UserRepository.class), mock(PasswordEncoder.class),
                mock(AccountMailService.class), mock(com.redhope.repository.BloodInventoryRepository.class));
        var actor = new User();
        assertThrows(AccessDeniedException.class, () -> service.toggleHospitalStatus(1L, actor));
        actor.setRole(Role.ROLE_SUPER_ADMIN);
        actor.setStatus(com.redhope.enums.UserStatus.BANNED);
        assertThrows(AccessDeniedException.class, () -> service.toggleHospitalStatus(1L, actor));
        verifyNoInteractions(hospitals);
    }
    @Test void onlyActiveSuperAdminCanEdit() {
        HospitalRepository hospitals = mock(HospitalRepository.class);
        HospitalService service = new HospitalService(hospitals, mock(UserRepository.class), mock(PasswordEncoder.class), mock(AccountMailService.class), mock(com.redhope.repository.BloodInventoryRepository.class));
        User hospitalAdmin = new User(); hospitalAdmin.setRole(Role.ROLE_HOSPITAL_ADMIN);
        User bannedAdmin = new User(); bannedAdmin.setRole(Role.ROLE_SUPER_ADMIN); bannedAdmin.setStatus(UserStatus.BANNED);
        for (User actor : new User[] { null, hospitalAdmin, bannedAdmin }) {
            assertThrows(AccessDeniedException.class, () -> service.updateHospital(1L, "Changed", "City", "Address", "h@example.test", "123", actor));
        }
        verifyNoInteractions(hospitals);
        User superAdmin = new User(); superAdmin.setRole(Role.ROLE_SUPER_ADMIN);
        Hospital hospital = new Hospital();
        when(hospitals.findById(1L)).thenReturn(Optional.of(hospital));
        when(hospitals.save(hospital)).thenReturn(hospital);
        service.updateHospital(1L, "Changed", "City", "Address", "h@example.test", "123", superAdmin);
        assertEquals("Changed", hospital.getName());
        verify(hospitals).save(hospital);
    }
}
