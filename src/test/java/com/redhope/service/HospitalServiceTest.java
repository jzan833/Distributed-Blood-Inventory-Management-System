package com.redhope.service;

import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HospitalServiceTest {

    private final HospitalRepository hospitals = mock(HospitalRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final HospitalService service = new HospitalService(hospitals, users, passwords);

    @Test
    void rejectsMissingAdminPasswordBeforeCreatingHospital() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.createHospital("Test Hospital", "Test City", "Address", "contact@example.test",
                        "123456", "Admin", "admin@example.test", null, new User()));

        assertEquals("A temporary admin password of at least 12 characters is required.", error.getMessage());
        verifyNoInteractions(hospitals, users, passwords);
    }

    @Test
    void rejectsShortAdminPasswordBeforeCreatingHospital() {
        assertThrows(IllegalArgumentException.class,
                () -> service.createHospital("Test Hospital", "Test City", "Address", "contact@example.test",
                        "123456", "Admin", "admin@example.test", "short", new User()));

        verifyNoInteractions(hospitals, users, passwords);
    }

    @Test
    void encodesTheSuppliedAdminPassword() {
        String suppliedPassword = "example-strong-value";
        when(hospitals.findByNameAndCity("Test Hospital", "Test City")).thenReturn(Optional.empty());
        when(hospitals.save(any(Hospital.class))).thenAnswer(invocation -> {
            Hospital hospital = invocation.getArgument(0);
            hospital.setId(42L);
            return hospital;
        });
        when(passwords.encode(suppliedPassword)).thenReturn("encoded-value");

        service.createHospital("Test Hospital", "Test City", "Address", "contact@example.test",
                "123456", "Admin", "admin@example.test", suppliedPassword, new User());

        verify(passwords).encode(suppliedPassword);
        verify(users).save(argThat(user -> "encoded-value".equals(user.getPassword())
                && Long.valueOf(42L).equals(user.getHospitalId())));
    }
}
