package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.redhope.RedHopeApplication;
import com.redhope.repository.UserRepository;
import com.redhope.enums.Role;
import com.redhope.service.AccountActionTokenService.Purpose;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Opt-in only. Most tests roll back; the concurrency test retains synthetic records. */
@EnabledIfEnvironmentVariable(named="REDHOPE_LOCAL_DB_VERIFY", matches="true")
@SpringBootTest(classes=RedHopeApplication.class, properties="redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
@Transactional
class T04LocalDatabaseIntegrationTest {
    private static final String ALLOWED_URL="jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry r) {
        if (!ALLOWED_URL.equals(System.getenv("V2_DATABASE_URL"))) throw new IllegalStateException("Unexpected database target");
        r.add("spring.datasource.url", () -> ALLOWED_URL);
        r.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        r.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
        r.add("spring.mail.host", () -> "sandbox.smtp.mailtrap.io");
        r.add("spring.sql.init.mode", () -> "never");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        r.add("spring.flyway.clean-disabled", () -> "true");
        r.add("redhope.public-base-url", () -> "http://127.0.0.1:18081");
    }
    @Autowired OperatorAccountService operator;
    @Autowired HospitalService hospitals;
    @Autowired UserService statuses;
    @Autowired AccountActionTokenService tokens;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired MockMvc mvc;
    @MockBean AccountMailService mail;

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void concurrentHospitalOnboardingWithSameAdminEmailCommitsOnlyOnce() throws Exception {
        var actor = users.findById(6L).filter(u -> "Synthetic Browser Admin".equals(u.getFullName()))
                .orElseThrow(() -> new IllegalStateException("Synthetic browser fixture is required"));
        String suffix = java.util.UUID.randomUUID().toString();
        String prefix = "T04 concurrent onboarding " + suffix;
        String email = "concurrent-" + suffix + "@example.test";
        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.List<java.util.concurrent.Future<Boolean>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String name = prefix + " " + i;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                    try {
                        hospitals.createHospital(name, "Synthetic City", "Synthetic Address", "concurrency@example.test",
                                "5550100", "Synthetic Admin", email, null, actor);
                        return true;
                    } catch (IllegalArgumentException | org.springframework.dao.DataIntegrityViolationException expected) {
                        return false;
                    }
                }));
            }
            assertTrue(ready.await(10, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            int succeeded = 0;
            for (var result : results) if (result.get(30, java.util.concurrent.TimeUnit.SECONDS)) succeeded++;
            assertEquals(1, succeeded);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email=? AND role_id='ROLE_HOSPITAL_ADMIN'", Integer.class, email));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM hospitals WHERE name IN (?, ?)", Integer.class, prefix + " 0", prefix + " 1"));
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
    }

    @Test void liveLoginRoleMatrixAndAccountSuspension() throws Exception {
        var superAdmin = users.findById(6L).filter(u -> "Synthetic Browser Admin".equals(u.getFullName()))
                .orElseThrow(() -> new IllegalStateException("Synthetic browser fixture is required"));
        String suffix = java.util.UUID.randomUUID().toString();
        String password = "synthetic-test-password";
        superAdmin.setPassword(passwords.encode(password));
        users.saveAndFlush(superAdmin);
        var hospital = hospitals.createHospital("Role matrix " + suffix, "Synthetic City", "Synthetic Address",
                "matrix@example.test", "5550088", "Synthetic Admin", "matrix-admin-" + suffix + "@example.test", null, superAdmin);
        var hospitalAdmin = users.findByEmail("matrix-admin-" + suffix + "@example.test").orElseThrow();
        hospitalAdmin.setPassword(passwords.encode(password));
        users.saveAndFlush(hospitalAdmin);
        var user = new com.redhope.entity.User();
        user.setFullName("Synthetic User"); user.setEmail("matrix-user-" + suffix + "@example.test");
        user.setPassword(passwords.encode(password)); user.setPhone("5550088"); user.setCity("Synthetic City");
        user.setBloodType(com.redhope.enums.BloodType.O_POSITIVE); user.setRole(Role.ROLE_USER);
        user = users.saveAndFlush(user);
        String[] paths = {"/user/dashboard", "/hospital/dashboard", "/admin/dashboard"};
        var accounts = new com.redhope.entity.User[]{user, hospitalAdmin, superAdmin};
        for (int i = 0; i < accounts.length; i++) {
            var login = mvc.perform(post("/login").with(csrf()).param("email", accounts[i].getEmail())
                    .param("password", password)).andExpect(redirectedUrl(paths[i])).andReturn();
            var session = (MockHttpSession) login.getRequest().getSession(false);
            for (int j = 0; j < paths.length; j++) {
                mvc.perform(get(paths[j]).session(session)).andExpect(status().is(i == j ? 200 : 403));
            }
        }
        statuses.banUser(user.getId());
        mvc.perform(post("/login").with(csrf()).param("email", user.getEmail()).param("password", password))
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test void realSetupRecoveryAndSessionRevocationWithCsrf() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(users.countByRole(Role.ROLE_SUPER_ADMIN) == 0,
                "Bootstrap test requires a database with no existing super admin; existing records are preserved");
        operator.bootstrap("Synthetic Admin", "t04-admin@example.test", "5550001", "Synthetic City");
        var user=users.findByEmail("t04-admin@example.test").orElseThrow();
        verify(mail).sendPasswordLink(user.getId(), user.getEmail(), Purpose.PASSWORD_SETUP);
        String setup=tokens.issue(user.getId(), Purpose.PASSWORD_SETUP, Duration.ofMinutes(30));
        mvc.perform(post("/account/password").param("id", user.getId().toString()).param("token", setup)
                .param("purpose", "setup").param("password", "synthetic-password"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/account/password").with(csrf()).param("id", user.getId().toString()).param("token", setup)
                .param("purpose", "setup").param("password", "synthetic-password"))
                .andExpect(redirectedUrl("/login?passwordChanged"));
        assertTrue(passwords.matches("synthetic-password", users.findById(user.getId()).orElseThrow().getPassword()));
        assertFalse(tokens.consume(setup, user.getId(), Purpose.PASSWORD_SETUP));
        var result=mvc.perform(post("/login").with(csrf()).param("email", "t04-admin@example.test")
                .param("password", "synthetic-password")).andExpect(redirectedUrl("/admin/dashboard")).andReturn();
        var session=(MockHttpSession) result.getRequest().getSession(false);
        AtomicReference<String> recovery=new AtomicReference<>();
        doAnswer(inv -> { recovery.set(inv.getArgument(2)); return null; }).when(mail).sendRecoveryLink(eq(user.getId()), eq("t04-new@example.test"), anyString());
        operator.startRecovery(user.getId(), "t04-admin@example.test", "5550001", "t04-new@example.test", "synthetic.operator", "PHONE");
        assertNotNull(recovery.get());
        assertTrue(users.findByEmail("t04-admin@example.test").isPresent());
        mvc.perform(post("/account/recovery").param("id", user.getId().toString()).param("token", recovery.get())).andExpect(status().isForbidden());
        mvc.perform(post("/account/recovery").with(csrf()).param("id", user.getId().toString()).param("token", recovery.get()))
                .andExpect(status().isOk()).andExpect(model().attribute("success", true));
        assertTrue(users.findByEmail("t04-new@example.test").isPresent());
        assertFalse(operator.completeRecovery(user.getId(), recovery.get()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM super_admin_recovery WHERE user_id=? AND completed_at IS NOT NULL", Integer.class, user.getId()));
        mvc.perform(get("/admin/dashboard").session(session)).andExpect(status().isUnauthorized());
        assertTrue(session.isInvalid());
    }

    @Test void realHospitalOnboardingUniquenessAndPasswordReset() throws Exception {
        var actor=users.findById(6L).filter(u -> "Synthetic Browser Admin".equals(u.getFullName()))
                .orElseThrow(() -> new IllegalStateException("Synthetic browser fixture is required"));
        var hospital=hospitals.createHospital("T04 Synthetic Hospital", "Synthetic City", "Synthetic Address",
                "t04-hospital@example.test", "5550088", "Synthetic Hospital Admin", "t04-hospital-admin@example.test", null, actor);
        var admin=users.findByEmail("t04-hospital-admin@example.test").orElseThrow();
        assertEquals(Role.ROLE_HOSPITAL_ADMIN, admin.getRole()); assertEquals(hospital.getId(), admin.getHospitalId());
        verify(mail).sendPasswordLink(admin.getId(), admin.getEmail(), Purpose.PASSWORD_SETUP);
        assertThrows(IllegalArgumentException.class, () -> statuses.banUser(actor.getId()));
        statuses.banUser(admin.getId());
        assertFalse(new CustomUserDetailsService(users).loadUserByUsername(admin.getEmail()).isEnabled());
        statuses.unbanUser(admin.getId());
        assertTrue(new CustomUserDetailsService(users).loadUserByUsername(admin.getEmail()).isEnabled());
        jdbc.execute("SAVEPOINT duplicate_hospital_admin");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO users (created_at,updated_at,version,email,password,full_name,phone,blood_type,city,role_id,status,email_verified,hospital_id) " +
                "VALUES (UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),0,?,'unused-hash','Synthetic Duplicate','5550088','O_POSITIVE','Synthetic City','ROLE_HOSPITAL_ADMIN','ACTIVE',0,?)",
                "t04-duplicate@example.test", hospital.getId()));
        jdbc.execute("ROLLBACK TO SAVEPOINT duplicate_hospital_admin");
        jdbc.execute("SAVEPOINT duplicate_super_admin");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO users (created_at,updated_at,version,email,password,full_name,phone,blood_type,city,role_id,status,email_verified,hospital_id) " +
                "VALUES (UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),0,?,'unused-hash','Synthetic Duplicate','5550088','O_POSITIVE','Synthetic City','ROLE_SUPER_ADMIN','ACTIVE',0,NULL)",
                "t04-duplicate-super@example.test"));
        jdbc.execute("ROLLBACK TO SAVEPOINT duplicate_super_admin");
        String token=tokens.issue(admin.getId(), Purpose.PASSWORD_RESET, Duration.ofMinutes(30));
        mvc.perform(post("/account/password").with(csrf()).param("id", admin.getId().toString()).param("token",token)
                .param("purpose","reset").param("password","synthetic-hospital-password"))
                .andExpect(redirectedUrl("/login?passwordChanged"));
        assertTrue(passwords.matches("synthetic-hospital-password", users.findById(admin.getId()).orElseThrow().getPassword()));
        assertFalse(tokens.consume(token,admin.getId(),Purpose.PASSWORD_RESET));
    }

    @Test void realExpiredRecoveryTokenAndRoleBoundaries() {
        org.junit.jupiter.api.Assumptions.assumeTrue(users.countByRole(Role.ROLE_SUPER_ADMIN) == 0,
                "Bootstrap/expiry test requires a database with no existing super admin; existing records are preserved");
        operator.bootstrap("Synthetic Admin", "t04-expiry@example.test", "5550002", "Synthetic City");
        var user=users.findByEmail("t04-expiry@example.test").orElseThrow();
        AtomicReference<String> recovery=new AtomicReference<>();
        doAnswer(inv -> { recovery.set(inv.getArgument(2)); return null; }).when(mail).sendRecoveryLink(eq(user.getId()), eq("t04-expiry-new@example.test"), anyString());
        operator.startRecovery(user.getId(), user.getEmail(), "5550002", "t04-expiry-new@example.test", "synthetic.operator", "IN_PERSON");
        jdbc.update("UPDATE account_action_tokens SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE token_hash=?", AccountActionTokenService.hash(recovery.get()));
        assertFalse(operator.completeRecovery(user.getId(), recovery.get()));
        assertTrue(users.findByEmail("t04-expiry@example.test").isPresent());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM super_admin_recovery WHERE user_id=? AND completed_at IS NOT NULL", Integer.class, user.getId()));
    }
}
