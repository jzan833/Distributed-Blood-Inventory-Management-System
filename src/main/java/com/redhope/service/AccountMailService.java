package com.redhope.service;

import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountMailService {
    private final AccountActionTokenService tokens;
    private final AccountMailQueue queue;
    private final AccountMailProtection protection;
    private final String baseUrl;

    public AccountMailService(AccountActionTokenService tokens, AccountMailQueue queue, AccountMailProtection protection,
            @Value("${redhope.public-base-url:}") String baseUrl) {
        this.tokens=tokens; this.queue=queue; this.protection=protection; this.baseUrl=baseUrl;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void sendPasswordLink(long userId, String email, AccountActionTokenService.Purpose purpose) {
        validateBaseUrl();
        boolean setup = purpose == AccountActionTokenService.Purpose.PASSWORD_SETUP;
        if (!setup && purpose != AccountActionTokenService.Purpose.PASSWORD_RESET) throw new IllegalArgumentException("Invalid purpose");
        String token = tokens.issue(userId, purpose, Duration.ofMinutes(30));
        queue.enqueue(userId,email,token,purpose);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void sendRecoveryLink(long userId, String email, String token) {
        validateBaseUrl();
        queue.enqueue(userId,email,token,AccountActionTokenService.Purpose.EMAIL_RECOVERY);
    }

    public void validateBaseUrl() {
        trustedBaseUrl(baseUrl); protection.validateKey();
    }

    static String trustedBaseUrl(String baseUrl) {
        URI uri;
        try { uri = URI.create(baseUrl); } catch (RuntimeException ex) { throw new IllegalStateException("Configure redhope.public-base-url"); }
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null ||
                !("https".equalsIgnoreCase(uri.getScheme()) || ("http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()))))
            throw new IllegalStateException("Configure a trusted HTTPS redhope.public-base-url");
        return baseUrl.replaceAll("/$", "");
    }
}
