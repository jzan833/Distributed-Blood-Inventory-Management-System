package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AccountMailServiceTest {
    @Test void rejectsUntrustedOriginAndMissingKeyBeforeIssuingToken() {
        var tokens=mock(AccountActionTokenService.class);var queue=mock(AccountMailQueue.class);
        var protection=mock(AccountMailProtection.class);
        var service=new AccountMailService(tokens,queue,protection,"http://external.test");
        assertThrows(IllegalStateException.class,()->service.sendPasswordLink(1,"admin@example.test",AccountActionTokenService.Purpose.PASSWORD_SETUP));
        verifyNoInteractions(tokens,queue);
        var missing=new AccountMailService(tokens,queue,new AccountMailProtection(""),"https://example.test");
        assertThrows(IllegalStateException.class,()->missing.sendPasswordLink(1,"admin@example.test",AccountActionTokenService.Purpose.PASSWORD_SETUP));
        verifyNoInteractions(tokens,queue);
    }
    @Test void passwordAndRecoveryOnlyQueueInsideSourceTransaction() {
        var tokens=mock(AccountActionTokenService.class);var queue=mock(AccountMailQueue.class);
        var service=new AccountMailService(tokens,queue,mock(AccountMailProtection.class),"https://example.test");
        when(tokens.issue(1L,AccountActionTokenService.Purpose.PASSWORD_SETUP,Duration.ofMinutes(30))).thenReturn("synthetic-token");
        service.sendPasswordLink(1,"admin@example.test",AccountActionTokenService.Purpose.PASSWORD_SETUP);
        verify(queue).enqueue(1,"admin@example.test","synthetic-token",AccountActionTokenService.Purpose.PASSWORD_SETUP);
        service.sendRecoveryLink(1,"replacement@example.test","verified-recovery-token");
        verify(queue).enqueue(1,"replacement@example.test","verified-recovery-token",AccountActionTokenService.Purpose.EMAIL_RECOVERY);
    }
}
