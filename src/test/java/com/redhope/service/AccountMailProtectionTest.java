package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class AccountMailProtectionTest {
    @Test void authenticatedEncryptionRejectsWrongKeyContextAndTampering() {
        byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        var protection=new AccountMailProtection(Base64.getEncoder().encodeToString(key));
        String plaintext="synthetic action token and address",context="account-mail:1:setup";
        String sealed=protection.seal(plaintext,context);
        assertFalse(sealed.contains(plaintext));assertEquals(plaintext,protection.open(sealed,context));
        assertNotEquals(sealed,protection.seal(plaintext,context));
        assertThrows(IllegalStateException.class,()->protection.open(sealed,context+"other"));
        key[0]^=1;var wrongKey=new AccountMailProtection(Base64.getEncoder().encodeToString(key));
        assertThrows(IllegalStateException.class,()->wrongKey.open(sealed,context));
        assertThrows(IllegalStateException.class,()->protection.open(sealed.substring(0,sealed.length()-4)+"AAAA",context));
        assertThrows(IllegalStateException.class,()->new AccountMailProtection("").validateKey());
    }
    @Test void smtpDiagnosticsNeverReturnProviderText() {
        var failure=new org.springframework.mail.MailSendException("private credentials and recipient",new java.net.SocketTimeoutException("secret"));
        assertEquals("SMTP_TIMEOUT",MailFailureCode.classify(failure));
        assertEquals("SMTP_AUTHENTICATION",MailFailureCode.classify(new org.springframework.mail.MailAuthenticationException("private")));
    }
}
