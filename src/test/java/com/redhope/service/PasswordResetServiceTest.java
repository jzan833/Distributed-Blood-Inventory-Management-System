package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.redhope.entity.User;
import com.redhope.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class PasswordResetServiceTest {
    @Test void validTokenUpdatesPasswordAndInvalidTokenDoesNot() {
        var tokens = mock(AccountActionTokenService.class);
        var users = mock(UserRepository.class);
        var encoder = mock(PasswordEncoder.class);
        var service = new PasswordResetService(tokens, users, encoder);
        var user = new User(); user.setPassword("old-hash");
        when(users.findLockedById(1L)).thenReturn(Optional.of(user));
        when(tokens.consume("synthetic-token", 1L, AccountActionTokenService.Purpose.PASSWORD_RESET)).thenReturn(false, true);
        when(encoder.encode("new-password")).thenReturn("new-hash");
        assertFalse(service.reset(1L, "synthetic-token", "new-password"));
        assertEquals("old-hash", user.getPassword());
        verify(users, never()).save(any());
        assertTrue(service.reset(1L, "synthetic-token", "new-password"));
        assertEquals("new-hash", user.getPassword());
        verify(users).save(user);
    }

    @Test void rejectsInvalidPasswordBeforeLookingUpAccount() {
        var tokens = mock(AccountActionTokenService.class);
        var users = mock(UserRepository.class);
        var encoder = mock(PasswordEncoder.class);
        var service = new PasswordResetService(tokens, users, encoder);
        assertFalse(service.reset(1L, "x", "short"));
        assertFalse(service.reset(1L, "x", " ".repeat(8)));
        assertFalse(service.reset(1L, "x", "x".repeat(73)));
        verifyNoInteractions(tokens, users, encoder);
    }
}
