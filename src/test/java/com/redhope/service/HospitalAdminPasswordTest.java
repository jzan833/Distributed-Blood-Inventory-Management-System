package com.redhope.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class HospitalAdminPasswordTest {
    @Test
    void adminWithoutEmailIsRejectedBeforeAnyDataIsWritten() {
        HospitalRepository hospitals = mock(HospitalRepository.class);
        UserRepository users = mock(UserRepository.class);
        HospitalService service = new HospitalService(hospitals, users, mock(PasswordEncoder.class), mock(AccountMailService.class), mock(com.redhope.repository.BloodInventoryRepository.class));
        var actor = new com.redhope.entity.User();
        actor.setRole(com.redhope.enums.Role.ROLE_SUPER_ADMIN);
        for (String password : new String[] { null, "", "  " }) {
            assertThrows(IllegalArgumentException.class, () -> service.createHospital(
                    "Hospital", "City", "Address", "hospital@example.test", "123456",
                    "Admin", null, password, actor));
        }
        verifyNoInteractions(hospitals, users);
    }
    @Test
    void submittedTemporaryPasswordIsRejectedBeforeAnyDataIsWritten() {
        HospitalRepository hospitals = mock(HospitalRepository.class);
        UserRepository users = mock(UserRepository.class);
        HospitalService service = new HospitalService(hospitals, users, mock(PasswordEncoder.class), mock(AccountMailService.class), mock(com.redhope.repository.BloodInventoryRepository.class));
        var actor = new com.redhope.entity.User();
        actor.setRole(com.redhope.enums.Role.ROLE_SUPER_ADMIN);
        assertThrows(IllegalArgumentException.class, () -> service.createHospital(
                "Hospital", "City", "Address", "hospital@example.test", "123456",
                "Admin", "admin@example.test", "temporary-password", actor));
        verifyNoInteractions(hospitals, users);
    }

}
