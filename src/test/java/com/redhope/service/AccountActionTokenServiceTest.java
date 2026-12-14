package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class AccountActionTokenServiceTest {
    @Test void issueStoresOnlyHashAndExpiry() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        var service = new AccountActionTokenService(jdbc, Clock.fixed(now, ZoneOffset.UTC));
        String token = service.issue(7, AccountActionTokenService.Purpose.EMAIL_RECOVERY, Duration.ofMinutes(5));
        ArgumentCaptor<Object> storedHash = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(startsWith("INSERT"), storedHash.capture(), eq(7L), eq("EMAIL_RECOVERY"),
                eq(LocalDateTime.of(2026, 1, 1, 0, 5)));
        assertEquals(43, token.length());
        assertNotEquals(token, storedHash.getValue());
        assertEquals(64, storedHash.getValue().toString().length());
        assertThrows(IllegalArgumentException.class, () -> service.issue(7, AccountActionTokenService.Purpose.EMAIL_RECOVERY, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> service.issue(7, AccountActionTokenService.Purpose.EMAIL_RECOVERY, Duration.ofMinutes(6)));
        assertThrows(IllegalArgumentException.class, () -> service.issue(7, AccountActionTokenService.Purpose.EMAIL_RECOVERY, Duration.ofMinutes(4)));
    }

    @Test void consumeUsesConditionalUpdateAndRejectsMalformedTokens() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var service = new AccountActionTokenService(jdbc, Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        assertFalse(service.consume("invalid", 7, AccountActionTokenService.Purpose.PASSWORD_RESET));
        verifyNoInteractions(jdbc);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 0);
        String token = "A".repeat(43);
        assertTrue(service.consume(token, 7, AccountActionTokenService.Purpose.PASSWORD_RESET));
        assertFalse(service.consume(token, 7, AccountActionTokenService.Purpose.PASSWORD_RESET));
        verify(jdbc, times(2)).update(contains("consumed_at IS NULL AND expires_at > ?"), any(Object[].class));
    }
}
