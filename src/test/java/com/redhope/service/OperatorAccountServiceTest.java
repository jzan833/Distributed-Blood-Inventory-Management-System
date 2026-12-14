package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.repository.UserRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;

class OperatorAccountServiceTest {
    UserRepository users = mock(UserRepository.class);
    AccountActionTokenService tokens = mock(AccountActionTokenService.class);
    AccountMailService mail = mock(AccountMailService.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OperatorAccountService service = new OperatorAccountService(users, tokens, mail, encoder, jdbc);
    final String token = "A".repeat(43);
    User account;
    @BeforeEach void setup() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(3);
        account = new User(); account.setId(1L); account.setEmail("old@example.test"); account.setPhone("123"); account.setRole(Role.ROLE_SUPER_ADMIN);
        when(users.findLockedById(1L)).thenReturn(Optional.of(account));
    }
    @Test void bootstrapRefusesExistingSuperAdminAndNeverIssuesMail() {
        when(users.countByRole(Role.ROLE_SUPER_ADMIN)).thenReturn(1L);
        assertThrows(IllegalStateException.class, () -> service.bootstrap("Name", "new@example.test", "123", "City"));
        verify(users, never()).saveAndFlush(any()); verify(mail, never()).sendPasswordLink(anyLong(), anyString(), any());
    }
    @Test void bootstrapCreatesSuperAdminWithRandomEncodedSecretAndSetupLink() {
        when(users.countByRole(Role.ROLE_SUPER_ADMIN)).thenReturn(0L);
        when(encoder.encode(anyString())).thenReturn("encoded-random-secret");
        when(users.saveAndFlush(any())).thenAnswer(inv -> { User saved = inv.getArgument(0); saved.setId(42L); return saved; });
        service.bootstrap("Operator Admin", "new@example.test", "123", "City");
        var captured = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(captured.capture());
        assertEquals(Role.ROLE_SUPER_ADMIN, captured.getValue().getRole());
        assertEquals("encoded-random-secret", captured.getValue().getPassword());
        verify(mail).sendPasswordLink(42L, "new@example.test", AccountActionTokenService.Purpose.PASSWORD_SETUP);
    }
    @Test void missingMigrationsPreventBootstrap() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(2);
        assertThrows(IllegalStateException.class, () -> service.bootstrap("Name", "new@example.test", "123", "City"));
        verify(users, never()).saveAndFlush(any()); verifyNoInteractions(mail);
    }
    @Test void recoveryRequiresMatchedIdentityAndRecordsHashBeforeSending() {
        assertThrows(IllegalArgumentException.class, () -> service.startRecovery(1L, "wrong@example.test", "123", "new@example.test", "operator-1", "PHONE"));
        verify(tokens, never()).issue(anyLong(), any(), any());
        when(tokens.issue(1L, AccountActionTokenService.Purpose.EMAIL_RECOVERY, Duration.ofMinutes(5))).thenReturn(token);
        service.startRecovery(1L, "old@example.test", "123", "new@example.test", "operator-1", "PHONE");
        verify(jdbc).update(startsWith("INSERT INTO super_admin_recovery"), eq(AccountActionTokenService.hash(token)), eq(1L), eq("new@example.test"), eq("operator-1"), eq("PHONE"), anyString(), any());
        verify(mail).sendRecoveryLink(1L, "new@example.test", token);
        assertEquals("old@example.test", account.getEmail());
    }
    @SuppressWarnings("unchecked")
    @Test void emailChangesOnlyAfterValidTokenConsumption() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of("new@example.test"));
        when(tokens.consume(token, 1L, AccountActionTokenService.Purpose.EMAIL_RECOVERY)).thenReturn(false, true, false);
        assertFalse(service.completeRecovery(1L, token)); assertEquals("old@example.test", account.getEmail());
        assertTrue(service.completeRecovery(1L, token)); assertEquals("new@example.test", account.getEmail());
        verify(tokens).invalidatePasswordTokens(1L); verify(tokens).invalidateRecoveryTokens(1L);
        assertFalse(service.completeRecovery(1L, token));
    }
    @Test void inactiveSuperAdminCannotRecover() {
        account.setStatus(UserStatus.BANNED);
        assertFalse(service.completeRecovery(1L, token));
        verifyNoInteractions(tokens);
    }
}
