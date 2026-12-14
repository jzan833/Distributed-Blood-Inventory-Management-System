package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import com.redhope.RedHopeApplication;
import com.redhope.dto.request.BloodRequestDTO;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;

/** Opt-in only: retained synthetic data, isolated T06 target, mail always mocked. */
@EnabledIfEnvironmentVariable(named = "REDHOPE_T06_VERIFY", matches = "true")
@SpringBootTest(classes = RedHopeApplication.class, properties = "redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
class T06LocalDatabaseIntegrationTest {
    private static final String URL = "jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry r) {
        if (!URL.equals(System.getenv("V2_DATABASE_URL")) || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST")) ||
                !"2525".equals(System.getenv("SPRING_MAIL_PORT"))) throw new IllegalStateException("T06 isolated database/Sandbox configuration required");
        r.add("spring.datasource.url", () -> URL);
        r.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        r.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
        r.add("spring.flyway.enabled", () -> false); r.add("spring.sql.init.mode", () -> "never");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        r.add("redhope.requests.synthetic-evidence-enabled", () -> true);
    }
    @Autowired BloodRequestService requests;
    @Autowired HospitalService hospitals;
    @Autowired InventoryService inventory;
    @Autowired BloodRequestRepository requestRows;
    @Autowired BloodInventoryRepository stock;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
    @MockBean AccountMailService accountMail;
    @MockBean NotificationService mail;

    record Fixture(Hospital hospital, User admin, User user, User superAdmin) {}
    Fixture fixture(int units) {
        String suffix = UUID.randomUUID().toString();
        User superAdmin = users.findById(6L).filter(u -> u.getRole() == Role.ROLE_SUPER_ADMIN).orElseThrow();
        assertEquals("Synthetic Browser Admin", superAdmin.getFullName());
        String email = "t06-admin-" + suffix + "@example.test";
        Hospital hospital = hospitals.createHospital("T06 Synthetic " + suffix, "Synthetic City", "Synthetic Address",
                "synthetic@example.test", "5550100", "T06 Synthetic Admin", email, null, superAdmin);
        User admin = users.findByEmail(email).orElseThrow();
        inventory.updateStock(hospital, BloodType.O_POSITIVE, units, 1, 0, "Synthetic initial count", admin);
        return new Fixture(hospital, admin, saveUser("T06 Synthetic User", "t06-user-" + suffix, Role.ROLE_USER), superAdmin);
    }
    User saveUser(String name, String email, Role role) {
        User user = new User(); user.setFullName(name); user.setEmail(email + "@example.test"); user.setRole(role);
        user.setPhone("5550100"); user.setCity("Synthetic City"); user.setBloodType(BloodType.O_POSITIVE);
        user.setPassword(passwords.encode("synthetic-t06-password")); return users.saveAndFlush(user);
    }
    BloodRequestDTO form(Fixture f, int quantity) {
        var dto = new BloodRequestDTO(); dto.setHospitalId(f.hospital().getId()); dto.setQuantity(quantity);
        dto.setBloodType("O_POSITIVE"); dto.setUrgency("NORMAL"); dto.setRegion("Synthetic Region");
        dto.setNeededDate(LocalDate.now().plusDays(1)); dto.setContactPhone("5550100"); dto.setMedicalReason("Synthetic brief reason"); return dto;
    }
    BloodInventory persistedStock(Fixture f) { return stock.findByHospitalAndBloodType(f.hospital(), BloodType.O_POSITIVE).orElseThrow(); }

    @Test void reservationCancellationAndCompletionPersistExactlyOnce() {
        var f = fixture(5); var request = requests.createBloodRequest(form(f, 2), f.user());
        requests.approveRequest(request.getId(), f.hospital(), f.admin(), "Synthetic reviewed and approved");
        assertEquals(3, persistedStock(f).getUnitsAvailable()); assertEquals(2, persistedStock(f).getUnitsReserved());
        assertNull(persistedStock(f).getConfirmedAt());
        requests.requestCancellation(request.getId(), f.user(), "Synthetic cancellation request");
        assertEquals(2, persistedStock(f).getUnitsReserved());
        requests.declineCancellation(request.getId(), f.hospital(), f.admin(), "Synthetic review: collection still required");
        requests.completeRequest(request.getId(), f.hospital(), f.admin(), "Synthetic handover recorded");
        assertEquals(3, persistedStock(f).getUnitsAvailable()); assertEquals(0, persistedStock(f).getUnitsReserved());
        assertThrows(IllegalArgumentException.class, () -> requests.completeRequest(request.getId(), f.hospital(), f.admin(), "Repeated"));
        var cancelled = requests.createBloodRequest(form(f, 2), f.user());
        requests.approveRequest(cancelled.getId(), f.hospital(), f.admin(), "Synthetic reviewed");
        requests.requestCancellation(cancelled.getId(), f.user(), "Synthetic no longer needed");
        requests.cancelRequest(cancelled.getId(), f.hospital(), f.admin(), "Synthetic hospital review");
        assertEquals(3, persistedStock(f).getUnitsAvailable()); assertEquals(0, persistedStock(f).getUnitsReserved());
        assertThrows(IllegalArgumentException.class, () -> requests.cancelRequest(cancelled.getId(), f.hospital(), f.admin(), "Repeated"));
        assertEquals(5, requests.getTimeline(request.getId(), f.user()).size());
        assertEquals(RequestStatus.COMPLETED, requestRows.findById(request.getId()).orElseThrow().getStatus());
    }

    @Test void simultaneousApprovalsCannotOversubscribeAndSameRequestCannotReserveTwice() throws Exception {
        var f = fixture(3); var first = requests.createBloodRequest(form(f, 2), f.user());
        var second = requests.createBloodRequest(form(f, 2), f.user());
        assertEquals(1, race(f, first.getId(), second.getId()));
        assertEquals(1, persistedStock(f).getUnitsAvailable()); assertEquals(2, persistedStock(f).getUnitsReserved());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM blood_requests WHERE hospital_id=? AND status='APPROVED'", Integer.class, f.hospital().getId()));
        var same = fixture(5); var request = requests.createBloodRequest(form(same, 2), same.user());
        assertEquals(1, race(same, request.getId(), request.getId()));
        assertEquals(3, persistedStock(same).getUnitsAvailable()); assertEquals(2, persistedStock(same).getUnitsReserved());
    }
    int race(Fixture f, Long first, Long second) throws Exception {
        var pool = Executors.newFixedThreadPool(2); var start = new CountDownLatch(1); var ready = new CountDownLatch(2);
        try {
            var a = pool.submit(() -> approve(f, first, ready, start)); var b = pool.submit(() -> approve(f, second, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS)); start.countDown();
            return (a.get(30, TimeUnit.SECONDS) ? 1 : 0) + (b.get(30, TimeUnit.SECONDS) ? 1 : 0);
        } finally { start.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS)); }
    }
    boolean approve(Fixture f, Long id, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown(); assertTrue(start.await(10, TimeUnit.SECONDS));
        try { requests.approveRequest(id, f.hospital(), f.admin(), "Synthetic concurrent review"); return true; }
        catch (IllegalArgumentException ex) { return false; }
    }

    @Test void rollbackKeepsStockStatusTimelineAndSendsNoMail() {
        var f = fixture(3); var request = requests.createBloodRequest(form(f, 2), f.user()); reset(mail);
        var version = persistedStock(f).getVersion();
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            requests.approveRequest(request.getId(), f.hospital(), f.admin(), "Synthetic rollback review");
            throw new IllegalStateException("Synthetic failure before commit");
        }));
        assertEquals(3, persistedStock(f).getUnitsAvailable()); assertEquals(0, persistedStock(f).getUnitsReserved());
        assertEquals(version, persistedStock(f).getVersion());
        assertEquals(RequestStatus.PENDING, requestRows.findById(request.getId()).orElseThrow().getStatus());
        assertEquals(1, requests.getTimeline(request.getId(), f.user()).size()); verifyNoInteractions(mail);
    }
    @Test void notificationDispatchFailureCannotHideCommittedStatus() {
        var f = fixture(3); var request = requests.createBloodRequest(form(f, 2), f.user());
        doThrow(new org.springframework.core.task.TaskRejectedException("Synthetic executor failure")).when(mail).notifyRequesterOfStatusChange(any());
        requests.approveRequest(request.getId(), f.hospital(), f.admin(), "Synthetic approved");
        assertEquals(RequestStatus.APPROVED, requestRows.findById(request.getId()).orElseThrow().getStatus());
        assertEquals(2, requests.getTimeline(request.getId(), f.user()).size()); assertEquals(1, persistedStock(f).getUnitsAvailable());
    }
    @Test void evidenceInformationOwnershipAndTimelineArePrivate() throws Exception {
        var f = fixture(4); var dto = form(f, 2); dto.setForSelf(false);
        assertThrows(IllegalArgumentException.class, () -> requests.createBloodRequest(dto, f.user()));
        dto.setSyntheticEvidence(true); var request = requests.createBloodRequest(dto, f.user());
        requests.requestInformation(request.getId(), f.hospital(), f.admin(), "Synthetic <script>bad()</script> clarification", true);
        requests.respond(request.getId(), f.user(), "Synthetic requested information supplied", true);
        var owner = session(f.user());
        mvc.perform(get("/user/requests/" + request.getId()).session(owner).with(user(f.user().getEmail()).roles("USER")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("tel:5550100")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("&lt;script&gt;bad()&lt;/script&gt;")));
        mvc.perform(get("/hospital/requests/" + request.getId()).session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Available: 4; reserved: 0")));
        mvc.perform(get("/user/requests/" + request.getId() + "/evidence").session(session(f.user())).with(user(f.user().getEmail()).roles("USER")))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("SYNTHETIC TEST EVIDENCE")));
        User other = saveUser("T06 Synthetic Outsider", "t06-outside-" + UUID.randomUUID(), Role.ROLE_USER);
        mvc.perform(get("/user/requests/" + request.getId() + "/evidence").session(session(other)).with(user(other.getEmail()).roles("USER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/hospital/requests/" + request.getId() + "/evidence").session(session(f.superAdmin())).with(user(f.superAdmin().getEmail()).roles("SUPER_ADMIN")))
                .andExpect(status().isForbidden());
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> requests.getTimeline(request.getId(), other));
        var another = fixture(1);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> requests.approveRequest(request.getId(), another.hospital(), another.admin(), "Wrong hospital"));
    }
    @Test void realLoginCsrfAndCancellationFormsExerciseWorkflow() throws Exception {
        var f = fixture(3); var dto = form(f, 2); var request = requests.createBloodRequest(dto, f.user());
        mvc.perform(get("/user/requests/" + request.getId())).andExpect(status().is3xxRedirection());
        var login = mvc.perform(post("/login").with(csrf()).param("email", f.user().getEmail()).param("password", "synthetic-t06-password"))
                .andExpect(redirectedUrl("/user/dashboard")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(post("/user/requests/" + request.getId() + "/cancel").session(session).param("reason", "Synthetic cancel"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/user/requests/" + request.getId() + "/cancel").session(session).with(csrf()).param("reason", "Synthetic cancel"))
                .andExpect(redirectedUrl("/user/requests/" + request.getId()));
        assertTrue(requestRows.findById(request.getId()).orElseThrow().isCancellationRequested());
        assertEquals(3, persistedStock(f).getUnitsAvailable());
        mvc.perform(post("/hospital/requests/" + request.getId() + "/cancel").session(session(f.admin()))
                .with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN")).with(csrf()).param("reason", "Synthetic hospital cancellation review"))
                .andExpect(redirectedUrl("/hospital/requests/" + request.getId()));
        assertEquals(RequestStatus.CANCELLED, requestRows.findById(request.getId()).orElseThrow().getStatus());
    }
    @Test void insufficientStockAndSuspensionLeaveRequestPending() {
        var f = fixture(1); var request = requests.createBloodRequest(form(f, 2), f.user());
        assertThrows(IllegalArgumentException.class, () -> requests.approveRequest(request.getId(), f.hospital(), f.admin(), "Synthetic review"));
        assertEquals(1, persistedStock(f).getUnitsAvailable()); assertEquals(1, requests.getTimeline(request.getId(), f.user()).size());
        hospitals.toggleHospitalStatus(f.hospital().getId(), f.superAdmin());
        assertThrows(IllegalArgumentException.class, () -> requests.approveRequest(request.getId(), f.hospital(), f.admin(), "Synthetic review"));
        assertThrows(IllegalArgumentException.class, () -> requests.createBloodRequest(form(f, 1), f.user()));
        assertEquals(RequestStatus.PENDING, requestRows.findById(request.getId()).orElseThrow().getStatus());
    }
    MockHttpSession session(User actor) {
        var session = new MockHttpSession(); session.setAttribute("REDHOPE_CREDENTIAL_VERSION", AuthenticatedAccount.fingerprint(actor.getPassword())); return session;
    }
}
