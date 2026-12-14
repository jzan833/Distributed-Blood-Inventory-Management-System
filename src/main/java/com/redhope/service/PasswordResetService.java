package com.redhope.service;

import com.redhope.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Completes a reset in the same transaction that consumes its token. */
@Service
public class PasswordResetService {
    private final AccountActionTokenService tokens;
    private final UserRepository users;
    private final PasswordEncoder encoder;

    public PasswordResetService(AccountActionTokenService tokens, UserRepository users, PasswordEncoder encoder) {
        this.tokens = tokens;
        this.users = users;
        this.encoder = encoder;
    }

    @Transactional
    public boolean reset(long userId, String token, String password) {
        return change(userId, token, password, AccountActionTokenService.Purpose.PASSWORD_RESET);
    }

    @Transactional
    public boolean change(long userId, String token, String password, AccountActionTokenService.Purpose purpose) {
        if (purpose != AccountActionTokenService.Purpose.PASSWORD_RESET && purpose != AccountActionTokenService.Purpose.PASSWORD_SETUP) return false;
        if (password == null || password.isBlank() || password.length() < 6 || password.getBytes(StandardCharsets.UTF_8).length > 72) return false;
        var user = users.findLockedById(userId);
        if (user.isEmpty() || user.get().getStatus() != com.redhope.enums.UserStatus.ACTIVE || !tokens.consume(token, userId, purpose)) return false;
        tokens.invalidatePasswordTokens(userId);
        user.get().setEmailVerified(true);
        user.get().setPassword(encoder.encode(password));
        users.save(user.get());
        return true;
    }
}
