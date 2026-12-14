package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.redhope.RedHopeApplication;
import com.redhope.dto.request.BloodRequestDTO;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.concurrent.*;
import static org.mockito.Mockito.*;
import com.redhope.dto.request.DonationDTO;

/** Dedicated retained synthetic target only. Never connects or sends mail by default. */
@EnabledIfEnvironmentVariable(named = "REDHOPE_T08_VERIFY", matches = "true")
@SpringBootTest(classes = RedHopeApplication.class, properties = "redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
class T08LocalDatabaseIntegrationTest {
    static final String URL = "jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry r) {
        if (!URL.equals(System.getenv("V2_DATABASE_URL")) || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST")) ||
                !"2525".equals(System.getenv("SPRING_MAIL_PORT"))) throw new IllegalStateException("T08 isolated database/Sandbox configuration required");
        r.add("spring.datasource.url", () -> URL);
        r.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        r.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
        r.add("spring.flyway.enabled", () -> false); r.add("spring.sql.init.mode", () -> "never");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }
    @Autowired DonationService donations;
    @Autowired BloodDonationRepository rows;
    @Autowired HospitalRepository hospitals;
    @Autowired UserRepository users;
    @Autowired BloodInventoryRepository stock;
    @Autowired InventoryService inventory;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @MockBean AccountMailService accountMail;
    @MockBean NotificationService notifications;

    record Fixture(Hospital hospital, User donor, User admin) {}
    Fixture fixture() {
        String suffix = UUID.randomUUID().toString(); Hospital h = new Hospital();
        h.setName("T08 Synthetic " + suffix); h.setCity("Synthetic City"); h.setAddress("Synthetic Address");
        h.setContactEmail("synthetic@example.test"); h.setContactPhone("5550100"); h = hospitals.saveAndFlush(h);
        User donor = createUser(Role.ROLE_USER, null); User admin = createUser(Role.ROLE_HOSPITAL_ADMIN, h.getId());
        BloodInventory row = new BloodInventory(); row.setHospital(h); row.setBloodType(BloodType.A_POSITIVE);
        row.setUnitsAvailable(3); row.setUnitsReserved(1); stock.saveAndFlush(row);
        return new Fixture(h, donor, admin);
    }
    User createUser(Role role, Long hospitalId) {
        User u = new User(); u.setEmail("t08-" + UUID.randomUUID() + "@example.test"); u.setFullName("T08 Synthetic User");
        u.setPhone("5550100"); u.setCity("Synthetic City"); u.setPassword("synthetic-unusable-password-hash");
        u.setBloodType(BloodType.O_POSITIVE); u.setRole(role); u.setHospitalId(hospitalId); return users.saveAndFlush(u);
    }
    DonationDTO form(Fixture f) {
        var dto = new DonationDTO(); dto.setHospitalId(f.hospital().getId()); dto.setPreferredDate(LocalDate.now().plusDays(1));
        dto.setPreferredTime(LocalTime.NOON); dto.setHealthChecklistPassed(true); return dto;
    }
    BloodDonation approved(Fixture f) {
        var d = donations.createDonation(form(f), f.donor());
        donations.approveDonation(d.getId(), f.hospital(), f.admin(), "Synthetic appointment review"); return d;
    }
    BloodDonation completed(Fixture f) {
        var d = approved(f);
        // Synthetic clock fixture: emulate reaching the appointment date; no real visit is asserted.
        jdbc.update("UPDATE blood_donations SET preferred_date=? WHERE id=?", LocalDate.now(), d.getId());
        return donations.completeDonation(d.getId(), f.hospital(), f.admin(), BloodType.A_POSITIVE, "Synthetic visit recorded");
    }
    BloodInventory stock(Fixture f) { return stock.findByHospitalAndBloodType(f.hospital(), BloodType.A_POSITIVE).orElseThrow(); }
    MockHttpSession session(User u) {
        var session = new MockHttpSession(); session.setAttribute("REDHOPE_CREDENTIAL_VERSION", AuthenticatedAccount.fingerprint(u.getPassword())); return session;
    }
    @Test void completionAndPassedOrFailedCheckPersistWithoutDoubleStock() {
        var f = fixture(); var version = stock(f).getVersion(); var d = completed(f);
        assertEquals(3, stock(f).getUnitsAvailable()); assertEquals(DonationCheckResult.AWAITING, rows.findById(d.getId()).orElseThrow().getCheckResult());
        assertEquals(LocalDate.now(), users.findById(f.donor().getId()).orElseThrow().getLastDonationDate());
        donations.checkDonation(d.getId(), f.hospital(), f.admin(), true, "Synthetic usable confirmation");
        assertEquals(4, stock(f).getUnitsAvailable()); assertEquals(1, stock(f).getUnitsReserved());
        assertTrue(stock(f).getVersion() > version); assertNull(stock(f).getConfirmedAt());
        assertThrows(IllegalArgumentException.class, () -> donations.checkDonation(d.getId(), f.hospital(), f.admin(), true, "Replay"));
        var failed = fixture(); var bad = completed(failed);
        donations.checkDonation(bad.getId(), failed.hospital(), failed.admin(), false, "PRIVATE_FINDING_NOT_RETAINED");
        assertEquals(3, stock(failed).getUnitsAvailable()); assertEquals(DonationCheckResult.FAILED, rows.findById(bad.getId()).orElseThrow().getCheckResult());
        assertFalse(donations.getTimeline(bad.getId(), failed.donor()).toString().contains("PRIVATE_FINDING_NOT_RETAINED"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM donation_events WHERE donation_id=? AND reason LIKE '%PRIVATE_FINDING%'", Integer.class, bad.getId()));
    }
    @Test void informationRescheduleAlternativeAcceptanceCancellationAndEscaping() throws Exception {
        var f = fixture(); var d = donations.createDonation(form(f), f.donor()); Long id = d.getId();
        donations.requestInformation(id, f.hospital(), f.admin(), "Synthetic <script>bad()</script> clarification");
        donations.respond(id, f.donor(), "Synthetic response");
        donations.approveDonation(id, f.hospital(), f.admin(), "Synthetic approval");
        donations.reschedule(id, f.donor(), LocalDate.now().plusDays(2), LocalTime.of(10,0), "Synthetic date change");
        assertEquals(DonationStatus.PENDING, rows.findById(id).orElseThrow().getStatus());
        donations.proposeAlternative(id, f.hospital(), f.admin(), LocalDate.now().plusDays(3), LocalTime.of(11,0), "Synthetic alternative");
        assertEquals(DonationStatus.ALTERNATIVE_PROPOSED, rows.findById(id).orElseThrow().getStatus());
        assertThrows(IllegalArgumentException.class, () -> donations.completeDonation(id, f.hospital(), f.admin(), BloodType.A_POSITIVE, "Not accepted"));
        donations.acceptAlternative(id, f.donor(), "Synthetic acceptance");
        assertEquals(LocalDate.now().plusDays(3), rows.findById(id).orElseThrow().getPreferredDate());
        String base = "/user/donations/" + id;
        mvc.perform(get(base).session(session(f.donor())).with(user(f.donor().getEmail()).roles("USER")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("&lt;script&gt;bad()&lt;/script&gt;")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("tel:5550100")));
        mvc.perform(get("/hospital/donations/" + id).session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN")))
                .andExpect(status().isOk());
        mvc.perform(get("/hospital/donations").session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("/hospital/donations/" + id)));
        mvc.perform(get("/user/donate-blood").session(session(f.donor())).with(user(f.donor().getEmail()).roles("USER")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("preferredTime")));
        mvc.perform(post(base + "/cancel").session(session(f.donor())).with(user(f.donor().getEmail()).roles("USER")).param("reason", "Cancel"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/cancel").session(session(f.donor())).with(user(f.donor().getEmail()).roles("USER")).with(csrf()).param("reason", "Synthetic cancel"))
                .andExpect(redirectedUrl(base));
        assertEquals(DonationStatus.CANCELLED, rows.findById(id).orElseThrow().getStatus()); assertEquals(3, stock(f).getUnitsAvailable());
        var other = fixture();
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> donations.getVisibleDonation(id, other.donor()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> donations.rejectDonation(id, other.hospital(), other.admin(), "Wrong hospital"));
    }
    @Test void rollbackRevertsVisitIntervalStockCheckAndHistoryAndSuppressesMail() {
        var f = fixture(); var d = approved(f); Long id = d.getId();
        jdbc.update("UPDATE blood_donations SET preferred_date=? WHERE id=?", LocalDate.now(), id); reset(notifications);
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            donations.completeDonation(id, f.hospital(), f.admin(), BloodType.A_POSITIVE, "Synthetic rollback");
            throw new IllegalStateException("Synthetic rollback");
        }));
        assertNull(users.findById(f.donor().getId()).orElseThrow().getLastDonationDate());
        assertEquals(DonationStatus.APPROVED, rows.findById(id).orElseThrow().getStatus());
        assertEquals(2, donations.getTimeline(id, f.donor()).size()); verifyNoInteractions(notifications);
        donations.completeDonation(id, f.hospital(), f.admin(), BloodType.A_POSITIVE, "Synthetic completed"); reset(notifications);
        var version = stock(f).getVersion();
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            donations.checkDonation(id, f.hospital(), f.admin(), true, "Synthetic rollback"); throw new IllegalStateException("Rollback");
        }));
        assertEquals(3, stock(f).getUnitsAvailable()); assertEquals(version, stock(f).getVersion());
        assertEquals(DonationCheckResult.AWAITING, rows.findById(id).orElseThrow().getCheckResult());
        assertEquals(3, donations.getTimeline(id, f.donor()).size()); verifyNoInteractions(notifications);
        doThrow(new org.springframework.core.task.TaskRejectedException("Synthetic failure")).when(notifications).notifyDonorOfStatusChange(any(), any());
        donations.checkDonation(id, f.hospital(), f.admin(), true, "Synthetic usable check");
        assertEquals(4, stock(f).getUnitsAvailable()); assertEquals(DonationCheckResult.PASSED, rows.findById(id).orElseThrow().getCheckResult());
    }
    @Test void concurrentChecksAddExactlyOnceAndManualAdjustmentSharesHospitalLock() throws Exception {
        var f = fixture(); var d = completed(f);
        assertEquals(1, race(() -> check(f, d.getId()), () -> check(f, d.getId())));
        assertEquals(4, stock(f).getUnitsAvailable());
        var other = fixture(); var another = completed(other); long version = stock(other).getVersion();
        int successes = race(() -> check(other, another.getId()), () -> {
            try { inventory.updateStock(other.hospital(), BloodType.A_POSITIVE, 8, 1, version, "Synthetic count", other.admin()); return true; }
            catch (IllegalArgumentException ex) { return false; }
        });
        assertTrue(successes == 1 || successes == 2);
        assertEquals(successes == 2 ? 9 : 4, stock(other).getUnitsAvailable());
        assertEquals(1, stock(other).getUnitsReserved());
    }
    @Test void crossHospitalCompletionsForSameDonorRespectInterval() throws Exception {
        var a = fixture(); var b0 = fixture(); var b = new Fixture(b0.hospital(), a.donor(), b0.admin());
        var first = approved(a); var second = approved(b);
        jdbc.update("UPDATE blood_donations SET preferred_date=? WHERE id IN (?,?)", LocalDate.now(), first.getId(), second.getId());
        assertEquals(1, race(() -> complete(a, first.getId()), () -> complete(b, second.getId())));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM blood_donations WHERE donor_id=? AND status='COMPLETED'", Integer.class, a.donor().getId()));
        assertEquals(3, stock(a).getUnitsAvailable()); assertEquals(3, stock(b).getUnitsAvailable());
    }
    @Test void boundariesSuspensionAndLegacyRecordsRemainSafe() {
        var f = fixture();
        for (int days : new int[]{89,90,91}) {
            jdbc.update("UPDATE users SET last_donation_date=? WHERE id=?", LocalDate.now().minusDays(days), f.donor().getId());
            User current = users.findById(f.donor().getId()).orElseThrow();
            if (days == 89) assertThrows(IllegalArgumentException.class, () -> donations.createDonation(form(f), current));
            else donations.createDonation(form(f), current);
        }
        jdbc.update("UPDATE users SET last_donation_date=NULL WHERE id=?", f.donor().getId());
        var rejected = donations.createDonation(form(f), f.donor());
        donations.rejectDonation(rejected.getId(), f.hospital(), f.admin(), "Synthetic appointment cannot be accommodated");
        assertEquals(DonationStatus.REJECTED, rows.findById(rejected.getId()).orElseThrow().getStatus());
        assertEquals("Synthetic appointment cannot be accommodated", rows.findById(rejected.getId()).orElseThrow().getRejectionReason());
        var cancelled = approved(f);
        donations.cancelDonation(cancelled.getId(), f.hospital(), f.admin(), "Synthetic hospital cancellation");
        assertEquals(DonationStatus.CANCELLED, rows.findById(cancelled.getId()).orElseThrow().getStatus());
        var declined = donations.createDonation(form(f), f.donor());
        donations.proposeAlternative(declined.getId(), f.hospital(), f.admin(), LocalDate.now().plusDays(3), LocalTime.NOON, "Synthetic alternative");
        donations.declineAlternative(declined.getId(), f.donor(), "Synthetic declined");
        assertEquals(DonationStatus.PENDING, rows.findById(declined.getId()).orElseThrow().getStatus());
        assertNull(rows.findById(declined.getId()).orElseThrow().getProposedDate());
        var d = approved(f);
        jdbc.update("UPDATE blood_donations SET status='COMPLETED' WHERE id=?", d.getId());
        assertThrows(IllegalArgumentException.class, () -> donations.checkDonation(d.getId(), f.hospital(), f.admin(), true, "Legacy"));
        var pending = donations.createDonation(form(f), f.donor());
        jdbc.update("UPDATE hospitals SET status='SUSPENDED' WHERE id=?", f.hospital().getId());
        assertThrows(IllegalArgumentException.class, () -> donations.approveDonation(pending.getId(), f.hospital(), f.admin(), "Suspended"));
        assertThrows(IllegalArgumentException.class, () -> donations.createDonation(form(f), f.donor()));
        donations.cancelByDonor(pending.getId(), f.donor(), "Synthetic cancellation during suspension");
        assertEquals(3, stock(f).getUnitsAvailable());
    }
    boolean check(Fixture f, Long id) {
        try { donations.checkDonation(id, f.hospital(), f.admin(), true, "Synthetic concurrent check"); return true; }
        catch (IllegalArgumentException ex) { return false; }
    }
    boolean complete(Fixture f, Long id) {
        try { donations.completeDonation(id, f.hospital(), f.admin(), BloodType.A_POSITIVE, "Synthetic concurrent visit"); return true; }
        catch (IllegalArgumentException ex) { return false; }
    }
    int race(Callable<Boolean> first, Callable<Boolean> second) throws Exception {
        var pool = Executors.newFixedThreadPool(2); var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        try {
            Callable<Boolean> a = () -> { ready.countDown(); assertTrue(start.await(10, TimeUnit.SECONDS)); return first.call(); };
            Callable<Boolean> b = () -> { ready.countDown(); assertTrue(start.await(10, TimeUnit.SECONDS)); return second.call(); };
            var one = pool.submit(a); var two = pool.submit(b); assertTrue(ready.await(10, TimeUnit.SECONDS)); start.countDown();
            return (one.get(30, TimeUnit.SECONDS) ? 1 : 0) + (two.get(30, TimeUnit.SECONDS) ? 1 : 0);
        } finally { start.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS)); }
    }
}
