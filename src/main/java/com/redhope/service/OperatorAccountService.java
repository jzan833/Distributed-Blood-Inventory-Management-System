package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.repository.UserRepository;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The operator process must be protected by operating-system access controls. */
@Service
public class OperatorAccountService {
    private final UserRepository users;
    private final AccountActionTokenService tokens;
    private final AccountMailService mail;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;
    public OperatorAccountService(UserRepository users, AccountActionTokenService tokens, AccountMailService mail,
                                  PasswordEncoder encoder, JdbcTemplate jdbc) {
        this.users = users; this.tokens = tokens; this.mail = mail; this.encoder = encoder; this.jdbc = jdbc;
    }
    @Transactional
    public void bootstrap(String name, String email, String phone, String city) {
        requireText(name, 100); requireEmail(email); requireText(phone, 20); requireText(city, 100);
        requireMigrations();
        mail.validateBaseUrl();
        if (users.countByRole(Role.ROLE_SUPER_ADMIN) != 0 || users.existsByEmail(email))
            throw new IllegalStateException("A super admin or this email already exists");
        User user = new User(); user.setFullName(name); user.setEmail(email); user.setPhone(phone);
        user.setCity(city); user.setBloodType(BloodType.O_POSITIVE); user.setRole(Role.ROLE_SUPER_ADMIN);
        user.setPassword(encoder.encode(UUID.randomUUID().toString() + UUID.randomUUID()));
        user = users.saveAndFlush(user);
        mail.sendPasswordLink(user.getId(), user.getEmail(), AccountActionTokenService.Purpose.PASSWORD_SETUP);
    }
    @Transactional
    public void startRecovery(long id, String registeredEmail, String phone, String replacementEmail,
                              String operatorId, String verificationMethod) {
        requireEmail(registeredEmail); requireEmail(replacementEmail); requireText(phone, 20);
        if (operatorId == null || !operatorId.matches("[A-Za-z0-9._-]{1,100}")) throw new IllegalArgumentException("Invalid operator ID");
        if (!"PHONE".equals(verificationMethod) && !"IN_PERSON".equals(verificationMethod)) throw new IllegalArgumentException("Invalid verification method");
        requireMigrations();
        mail.validateBaseUrl();
        User user = users.findLockedById(id).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        if (user.getRole() != Role.ROLE_SUPER_ADMIN || user.getStatus() != UserStatus.ACTIVE ||
                !user.getEmail().equalsIgnoreCase(registeredEmail) || !user.getPhone().equals(phone))
            throw new IllegalArgumentException("Account verification did not match");
        if (user.getEmail().equalsIgnoreCase(replacementEmail) || users.existsByEmail(replacementEmail))
            throw new IllegalArgumentException("Replacement email is unavailable");
        tokens.invalidateRecoveryTokens(id);
        String token = tokens.issue(id, AccountActionTokenService.Purpose.EMAIL_RECOVERY, Duration.ofMinutes(5));
        jdbc.update("INSERT INTO super_admin_recovery (token_hash, user_id, replacement_email, operator_id, verification_method, verification_note, issued_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                AccountActionTokenService.hash(token), id, replacementEmail, operatorId, verificationMethod,
                "Operator confirmed registered email, phone, account ID and replacement email out of band.", LocalDateTime.now(ZoneOffset.UTC));
        mail.sendRecoveryLink(id, replacementEmail, token);
    }
    @Transactional
    public boolean completeRecovery(long id, String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return false;
        User user = users.findLockedById(id).orElse(null);
        if (user == null || user.getRole() != Role.ROLE_SUPER_ADMIN || user.getStatus() != UserStatus.ACTIVE) return false;
        var emails = jdbc.query("SELECT replacement_email FROM super_admin_recovery WHERE token_hash = ? AND user_id = ? AND completed_at IS NULL",
                (rs, row) -> rs.getString(1), AccountActionTokenService.hash(token), id);
        if (emails.size() != 1 || users.existsByEmail(emails.get(0))) return false;
        if (!tokens.consume(token, id, AccountActionTokenService.Purpose.EMAIL_RECOVERY)) return false;
        user.setEmail(emails.get(0)); user.setEmailVerified(true); users.saveAndFlush(user);
        tokens.invalidatePasswordTokens(id); tokens.invalidateRecoveryTokens(id);
        jdbc.update("UPDATE super_admin_recovery SET completed_at = ? WHERE token_hash = ? AND completed_at IS NULL",
                LocalDateTime.now(ZoneOffset.UTC), AccountActionTokenService.hash(token));
        return true;
    }
    private void requireMigrations() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('2','3','4') AND success = 1", Integer.class);
        if (count == null || count != 3) throw new IllegalStateException("V2, V3 and V4 migrations must be applied and verified first");
    }
    private static void requireText(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid input");
    }
    private static void requireEmail(String value) {
        requireText(value, 255);
        try { var address = new InternetAddress(value, true); address.validate();
            if (!value.equals(address.getAddress()) || !value.contains("@")) throw new IllegalArgumentException("Invalid email");
        } catch (AddressException ex) { throw new IllegalArgumentException("Invalid email"); }
    }
}
