package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccountOnboardingTest {
    @Test void creationRequiresSuperAdminAndIssuesSetupForTheNewAdmin() {
        var hospitals = mock(HospitalRepository.class); var users = mock(UserRepository.class);
        var encoder = mock(PasswordEncoder.class); var mail = mock(AccountMailService.class);
        var service = new HospitalService(hospitals, users, encoder, mail, mock(com.redhope.repository.BloodInventoryRepository.class));
        assertThrows(AccessDeniedException.class, () -> service.createHospital("H", "C", "A", "h@example.test", "123", "Admin", "a@example.test", null, new User()));
        verifyNoInteractions(hospitals, users, mail);
        var actor = new User(); actor.setRole(Role.ROLE_SUPER_ADMIN);
        var hospital = new Hospital(); hospital.setId(7L);
        when(hospitals.findByNameAndCity("H", "C")).thenReturn(Optional.empty());
        when(hospitals.save(any())).thenReturn(hospital);
        when(encoder.encode(anyString())).thenReturn("unusable-random-hash");
        when(users.save(any())).thenAnswer(inv -> { User admin = inv.getArgument(0); admin.setId(9L); return admin; });
        service.createHospital("H", "C", "A", "h@example.test", "123", "Admin", "a@example.test", null, actor);
        var saved = org.mockito.ArgumentCaptor.forClass(User.class); verify(users).save(saved.capture());
        assertEquals(Role.ROLE_HOSPITAL_ADMIN, saved.getValue().getRole()); assertEquals(7L, saved.getValue().getHospitalId());
        verify(mail).sendPasswordLink(9L, "a@example.test", AccountActionTokenService.Purpose.PASSWORD_SETUP);
    }
    @Test void setupTokenCannotBeReusedAsResetAndBannedUserCannotChangePassword() {
        var tokens = mock(AccountActionTokenService.class); var users = mock(UserRepository.class);
        var encoder = mock(PasswordEncoder.class); var service = new PasswordResetService(tokens, users, encoder);
        var user = new User(); when(users.findLockedById(1L)).thenReturn(Optional.of(user));
        when(tokens.consume("test", 1L, AccountActionTokenService.Purpose.PASSWORD_SETUP)).thenReturn(true, false);
        when(encoder.encode("password")).thenReturn("encoded");
        assertFalse(service.change(1L, "test", "password", AccountActionTokenService.Purpose.PASSWORD_RESET));
        assertTrue(service.change(1L, "test", "password", AccountActionTokenService.Purpose.PASSWORD_SETUP));
        assertFalse(service.change(1L, "test", "password", AccountActionTokenService.Purpose.PASSWORD_SETUP));
        verify(tokens).invalidatePasswordTokens(1L);
        user.setStatus(com.redhope.enums.UserStatus.BANNED);
        assertFalse(service.change(1L, "test", "password", AccountActionTokenService.Purpose.PASSWORD_SETUP));
        verify(tokens, times(2)).consume("test", 1L, AccountActionTokenService.Purpose.PASSWORD_SETUP);
    }
}
