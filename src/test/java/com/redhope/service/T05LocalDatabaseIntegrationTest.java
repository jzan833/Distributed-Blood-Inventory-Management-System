package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import com.redhope.RedHopeApplication;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.repository.BloodInventoryRepository;
import com.redhope.repository.UserRepository;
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

/** Explicit local-only integration test; it retains synthetic hospital and admin records. */
@EnabledIfEnvironmentVariable(named = "REDHOPE_LOCAL_DB_VERIFY", matches = "true")
@SpringBootTest(classes = RedHopeApplication.class, properties = "redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
class T05LocalDatabaseIntegrationTest {
    private static final String URL = "jdbc:mariadb://127.0.0.1:13306/redhope_t05_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry r) {
        if (!URL.equals(System.getenv("V2_DATABASE_URL")) || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST")))
            throw new IllegalStateException("Unexpected database or mail target");
        r.add("spring.datasource.url", () -> URL);
        r.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        r.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
        r.add("spring.flyway.enabled", () -> false);
        r.add("spring.sql.init.mode", () -> "never");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }
    @Autowired HospitalService hospitals;
    @Autowired InventoryService inventory;
    @Autowired BloodRequestService requests;
    @Autowired BloodInventoryRepository rows;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @MockBean AccountMailService mail;
    @MockBean NotificationService notifications;

    @Test void stockConfirmationConstraintsAndRollbackPersistCorrectly() {
        var fixture = fixture("integrity");
        var hospital = fixture.hospital(); var admin = fixture.admin();
        assertEquals(8, rows.findByHospitalOrderByBloodTypeAsc(hospital).size());
        var row = rows.findByHospitalAndBloodType(hospital, BloodType.O_POSITIVE).orElseThrow();
        assertNull(row.getConfirmedAt());
        // Give this synthetic row an unmistakably old time to detect callback failures.
        jdbc.update("UPDATE blood_inventory SET updated_at='2020-01-01', last_updated='2020-01-01', units_reserved=2 WHERE id=?", row.getId());
        inventory.updateStock(hospital, BloodType.O_POSITIVE, 7, 5, row.getVersion(), "Synthetic physical count", admin);
        var counted = rows.findById(row.getId()).orElseThrow();
        assertTrue(counted.getUpdatedAt().isAfter(java.time.LocalDateTime.of(2020, 1, 1, 0, 0)));
        assertTrue(counted.getLastUpdated().isAfter(java.time.LocalDateTime.of(2020, 1, 1, 0, 0)));
        assertNotNull(counted.getConfirmedAt());
        assertEquals(2, counted.getUnitsReserved());
        var confirmation = counted.getConfirmedAt();
        inventory.updateThreshold(hospital, BloodType.O_POSITIVE, 3, admin);
        var threshold = rows.findById(row.getId()).orElseThrow();
        assertEquals(confirmation, threshold.getConfirmedAt(), "Threshold changes must not reconfirm stock");

        var duplicate = assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "INSERT INTO blood_inventory (created_at,updated_at,version,hospital_id,blood_type,units_available,units_reserved,low_stock_threshold,last_updated) " +
                "SELECT created_at,updated_at,version,hospital_id,blood_type,units_available,units_reserved,low_stock_threshold,last_updated FROM blood_inventory WHERE id=?", row.getId()));
        assertEquals(1062, ((java.sql.SQLException) duplicate.getMostSpecificCause()).getErrorCode());
        assertThrows(IllegalArgumentException.class, () -> inventory.updateStock(hospital, BloodType.O_POSITIVE, 8, 3, threshold.getVersion(), " ", admin));
        assertThrows(IllegalArgumentException.class, () -> inventory.updateStock(hospital, BloodType.O_POSITIVE, 8, 3, threshold.getVersion(), "x".repeat(501), admin));
        assertThrows(IllegalArgumentException.class, () -> inventory.updateStock(hospital, null, 8, 3, threshold.getVersion(), "Synthetic", admin));
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            inventory.updateStock(hospital, BloodType.O_POSITIVE, 9, 3, threshold.getVersion(), "Synthetic rollback", admin);
            throw new IllegalStateException("Synthetic transaction failure");
        }));
        var rolledBack = rows.findById(row.getId()).orElseThrow();
        assertEquals(7, rolledBack.getUnitsAvailable()); assertEquals(threshold.getVersion(), rolledBack.getVersion());
        assertEquals(confirmation, rolledBack.getConfirmedAt());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_adjustments WHERE hospital_id=? AND reason='Synthetic rollback'", Integer.class, hospital.getId()));

        // The retained V1 donation bulk writer must invalidate earlier confirmation and versions.
        assertEquals(1, tx.execute(status -> rows.adjustStock(hospital, BloodType.O_POSITIVE, 1)).intValue());
        var automatic = rows.findById(row.getId()).orElseThrow();
        assertEquals(8, automatic.getUnitsAvailable()); assertEquals(2, automatic.getUnitsReserved());
        assertNull(automatic.getConfirmedAt()); assertTrue(automatic.getVersion() > threshold.getVersion());
        assertEquals(0, tx.execute(status -> rows.adjustStock(hospital, BloodType.O_POSITIVE, -9)).intValue());
        assertEquals(8, rows.findById(row.getId()).orElseThrow().getUnitsAvailable());
        assertThrows(IllegalArgumentException.class, () -> inventory.updateStock(hospital, BloodType.O_POSITIVE, 10, 3, threshold.getVersion(), "Synthetic stale count", admin));
    }

    @Test void suspensionAndRequestCreationSerializeInBothOrders() throws Exception {
        var fixture = fixture("suspension-race");
        var hospital = fixture.hospital(); var actor = fixture.actor();
        var requester = new User(); requester.setFullName("T05 Synthetic Requester");
        requester.setEmail("t05-race-" + UUID.randomUUID() + "@example.test"); requester.setPassword("synthetic-unusable-hash");
        requester.setPhone("5550100"); requester.setCity("Synthetic City"); requester.setBloodType(BloodType.O_POSITIVE);
        var savedRequester = users.saveAndFlush(requester);
        var dto = new com.redhope.dto.request.BloodRequestDTO(); dto.setHospitalId(hospital.getId());
        dto.setQuantity(1); dto.setRegion("Synthetic Region"); dto.setContactPhone("5550100"); dto.setNeededDate(java.time.LocalDate.now());
        dto.setBloodType("O_POSITIVE"); dto.setUrgency("NORMAL"); dto.setMedicalReason("Synthetic concurrency test reason");
        var pool = Executors.newFixedThreadPool(2);
        try {
            // Suspension holds the shared hospital lock before request creation starts.
            var suspended = new CountDownLatch(1); var release = new CountDownLatch(1);
            var suspension = pool.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactions)
                    .executeWithoutResult(status -> {
                        hospitals.toggleHospitalStatus(hospital.getId(), actor); suspended.countDown(); await(release);
                    }));
            try {
                assertTrue(suspended.await(10, TimeUnit.SECONDS));
                var started = new CountDownLatch(1);
                var request = pool.submit(() -> { started.countDown(); return requests.createBloodRequest(dto, savedRequester); });
                assertTrue(started.await(10, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> request.get(250, TimeUnit.MILLISECONDS));
                release.countDown(); suspension.get(30, TimeUnit.SECONDS);
                var rejected = assertThrows(ExecutionException.class, () -> request.get(30, TimeUnit.SECONDS));
                assertInstanceOf(IllegalArgumentException.class, rejected.getCause());
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM blood_requests WHERE hospital_id=?", Integer.class, hospital.getId()));
            } finally { release.countDown(); }

            hospitals.toggleHospitalStatus(hospital.getId(), actor);
            // A request that owns the lock first becomes an existing retained case.
            var created = new CountDownLatch(1); var commit = new CountDownLatch(1);
            var request = pool.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactions)
                    .execute(status -> {
                        var saved = requests.createBloodRequest(dto, savedRequester); created.countDown(); await(commit); return saved.getId();
                    }));
            try {
                if (!created.await(10, TimeUnit.SECONDS)) {
                    request.get(1, TimeUnit.SECONDS); // Surface a worker failure instead of hiding it behind the latch.
                    fail("Request worker did not reach the commit barrier");
                }
                var started = new CountDownLatch(1);
                var secondSuspension = pool.submit(() -> { started.countDown(); return hospitals.toggleHospitalStatus(hospital.getId(), actor); });
                assertTrue(started.await(10, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> secondSuspension.get(250, TimeUnit.MILLISECONDS));
                commit.countDown(); var id = request.get(30, TimeUnit.SECONDS);
                assertEquals(com.redhope.enums.HospitalStatus.SUSPENDED, secondSuspension.get(30, TimeUnit.SECONDS).getStatus());
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM blood_requests WHERE id=? AND status='PENDING'", Integer.class, id));
            } finally { commit.countDown(); }
        } finally { pool.shutdownNow(); assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS)); }
    }

    private void await(CountDownLatch latch) {
        try { if (!latch.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Synthetic test latch timeout"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
    }

    private record Fixture(com.redhope.entity.Hospital hospital, User admin, User actor) {}
    private Fixture fixture(String label) {
        String suffix = UUID.randomUUID().toString();
        User actor = users.findAll().stream().filter(u -> u.getRole() == com.redhope.enums.Role.ROLE_SUPER_ADMIN).findFirst()
                .orElseGet(() -> {
                    User user = new User(); user.setFullName("T05 Synthetic Super Admin");
                    user.setEmail("t05-super-" + suffix + "@example.test"); user.setPassword("synthetic-unusable-hash");
                    user.setPhone("5550100"); user.setCity("Synthetic City"); user.setBloodType(BloodType.O_POSITIVE);
                    user.setRole(com.redhope.enums.Role.ROLE_SUPER_ADMIN); return users.saveAndFlush(user);
                });
        assertEquals("T05 Synthetic Super Admin", actor.getFullName());
        String email = "t05-" + suffix + "@example.test";
        var hospital = hospitals.createHospital("T05 " + label + " " + suffix, "Synthetic City", "Synthetic Address",
                "t05@example.test", "5550100", "Synthetic Admin", email, null, actor);
        return new Fixture(hospital, users.findByEmail(email).orElseThrow(), actor);
    }

    @Test void suspendedHospitalRejectsNewRequestsAndKeepsExistingCase() {
        String suffix = UUID.randomUUID().toString();
        User actor = users.findAll().stream().filter(u -> u.getRole() == com.redhope.enums.Role.ROLE_SUPER_ADMIN).findFirst()
                .orElseGet(() -> {
                    User user = new User(); user.setFullName("T05 Synthetic Super Admin"); user.setEmail("t05-super-" + suffix + "@example.test");
                    user.setPhone("5550100"); user.setCity("Synthetic City"); user.setBloodType(BloodType.O_POSITIVE);
                    user.setRole(com.redhope.enums.Role.ROLE_SUPER_ADMIN); user.setPassword("synthetic-unusable-hash"); return users.saveAndFlush(user);
                });
        assertEquals("T05 Synthetic Super Admin", actor.getFullName());
        var hospital = hospitals.createHospital("T05 suspend " + suffix, "Synthetic City", "Synthetic Address", "t05@example.test",
                "5550100", "Synthetic Admin", "t05-suspend-admin-" + suffix + "@example.test", null, actor);
        User donor = new User(); donor.setFullName("T05 Synthetic Requester"); donor.setEmail("t05-requester-" + suffix + "@example.test");
        donor.setPhone("5550100"); donor.setCity("Synthetic City"); donor.setBloodType(BloodType.O_POSITIVE);
        donor.setPassword("synthetic-unusable-hash"); donor = users.saveAndFlush(donor);
        var dto = new com.redhope.dto.request.BloodRequestDTO(); dto.setHospitalId(hospital.getId());
        dto.setQuantity(1); dto.setRegion("Synthetic Region"); dto.setContactPhone("5550100"); dto.setNeededDate(java.time.LocalDate.now());
        dto.setBloodType("O_POSITIVE"); dto.setUrgency("NORMAL"); dto.setMedicalReason("Synthetic test reason");
        var existing = requests.createBloodRequest(dto, donor);
        hospitals.toggleHospitalStatus(hospital.getId(), actor);
        User finalDonor = donor;
        assertThrows(IllegalArgumentException.class, () -> requests.createBloodRequest(dto, finalDonor));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM blood_requests WHERE id=? AND status='PENDING'", Integer.class, existing.getId()));
        hospitals.toggleHospitalStatus(hospital.getId(), actor);
        assertNotNull(requests.createBloodRequest(dto, donor).getId());
    }

    @Test void concurrentAdjustmentsPersistAuditAndRejectStaleValues() throws Exception {
        String suffix = UUID.randomUUID().toString();
        User actor = users.findAll().stream().filter(u -> u.getRole() == com.redhope.enums.Role.ROLE_SUPER_ADMIN).findFirst()
                .orElseGet(() -> {
                    User synthetic = new User(); synthetic.setFullName("T05 Synthetic Super Admin");
                    synthetic.setEmail("t05-super-" + suffix + "@example.test"); synthetic.setPhone("5550100");
                    synthetic.setCity("Synthetic City"); synthetic.setBloodType(BloodType.O_POSITIVE);
                    synthetic.setRole(com.redhope.enums.Role.ROLE_SUPER_ADMIN); synthetic.setPassword("synthetic-unusable-hash");
                    return users.saveAndFlush(synthetic);
                });
        assertEquals("T05 Synthetic Super Admin", actor.getFullName());
        String email = "t05-admin-" + suffix + "@example.test";
        var hospital = hospitals.createHospital("T05 test " + suffix, "Synthetic City", "Synthetic Address",
                "t05@example.test", "5550100", "Synthetic Admin", email, null, actor);
        User admin = users.findByEmail(email).orElseThrow();
        var row = rows.findByHospitalAndBloodType(hospital, BloodType.O_POSITIVE).orElseThrow();
        assertEquals(0, row.getUnitsAvailable()); assertEquals(0, row.getUnitsReserved()); assertNull(row.getConfirmedAt());
        var originalTimestamp = row.getLastUpdated();
        long version = row.getVersion();
        var start = new CountDownLatch(1); var ready = new CountDownLatch(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> adjust(hospital, admin, version, 3, start, ready));
            var second = pool.submit(() -> adjust(hospital, admin, version, 5, start, ready));
            assertTrue(ready.await(10, TimeUnit.SECONDS)); start.countDown();
            assertNotEquals(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        } finally { start.countDown(); pool.shutdownNow(); }
        var persisted = rows.findByHospitalAndBloodType(hospital, BloodType.O_POSITIVE).orElseThrow();
        assertTrue(persisted.getUnitsAvailable() == 3 || persisted.getUnitsAvailable() == 5);
        assertNotNull(persisted.getConfirmedAt()); assertTrue(persisted.getVersion() > version);
        assertTrue(persisted.getLastUpdated().isAfter(originalTimestamp));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_adjustments WHERE hospital_id=? AND reason=?", Integer.class, hospital.getId(), "Synthetic count"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_adjustments WHERE hospital_id=? AND actor_id=? AND previous_units=0 AND new_units=?", Integer.class, hospital.getId(), admin.getId(), persisted.getUnitsAvailable()));
        assertThrows(IllegalArgumentException.class, () -> inventory.updateStock(hospital, BloodType.O_POSITIVE, 9, 5, version, "Stale", admin));
        var negativeReserved = assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("UPDATE blood_inventory SET units_reserved=-1 WHERE id=?", persisted.getId()));
        var negativeAvailable = assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("UPDATE blood_inventory SET units_available=-1 WHERE id=?", persisted.getId()));
        assertEquals(3819, ((java.sql.SQLException) negativeReserved.getMostSpecificCause()).getErrorCode());
        assertEquals(3819, ((java.sql.SQLException) negativeAvailable.getMostSpecificCause()).getErrorCode());
        User outsider = new User(); outsider.setRole(com.redhope.enums.Role.ROLE_HOSPITAL_ADMIN); outsider.setHospitalId(-1L);
        assertThrows(IllegalArgumentException.class, () -> inventory.updateStock(hospital, BloodType.O_POSITIVE, 9, 5, persisted.getVersion(), "Wrong hospital", outsider));
    }
    private boolean adjust(com.redhope.entity.Hospital hospital, User admin, long version, int units,
                           CountDownLatch start, CountDownLatch ready) throws Exception {
        ready.countDown(); if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
        try { inventory.updateStock(hospital, BloodType.O_POSITIVE, units, 5, version, "Synthetic count", admin); return true; }
        catch (IllegalArgumentException | org.springframework.dao.OptimisticLockingFailureException expected) { return false; }
    }

    @Test void inventoryFormAndAuditRespectRoleAndPersistReason() throws Exception {
        String suffix = UUID.randomUUID().toString();
        User actor = users.findAll().stream().filter(u -> u.getRole() == com.redhope.enums.Role.ROLE_SUPER_ADMIN).findFirst()
                .orElseGet(() -> {
                    User user = new User(); user.setFullName("T05 Synthetic Super Admin");
                    user.setEmail("t05-super-" + suffix + "@example.test"); user.setPhone("5550100"); user.setCity("Synthetic City");
                    user.setBloodType(BloodType.O_POSITIVE); user.setRole(com.redhope.enums.Role.ROLE_SUPER_ADMIN);
                    user.setPassword(passwords.encode("synthetic-test-password")); return users.saveAndFlush(user);
                });
        assertEquals("T05 Synthetic Super Admin", actor.getFullName());
        String email = "t05-web-" + suffix + "@example.test";
        var hospital = hospitals.createHospital("T05 web " + suffix, "Synthetic City", "Synthetic Address", "t05@example.test",
                "5550100", "Synthetic Admin", email, null, actor);
        User admin = users.findByEmail(email).orElseThrow(); admin.setPassword(passwords.encode("synthetic-test-password")); users.saveAndFlush(admin);
        var post = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/login")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .param("email", email).param("password", "synthetic-test-password");
        var login = mvc.perform(post).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/hospital/dashboard")).andReturn();
        var session = (org.springframework.mock.web.MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/hospital/inventory").session(session))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.containsString("Hospital confirmation needed")));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/hospital/inventory/update").session(session)
                .param("bloodType", "O_POSITIVE").param("unitsAvailable", "4").param("lowStockThreshold", "5")
                .param("version", "0").param("reason", "Synthetic stock count"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/hospital/inventory/update").session(session)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .param("bloodType", "O_POSITIVE").param("unitsAvailable", "4").param("lowStockThreshold", "5")
                .param("version", "0").param("reason", "Synthetic stock count <script>window.t05=true</script>"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.unitsAvailable").value(4));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/hospital/inventory/update").session(session)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .param("bloodType", "O_POSITIVE").param("unitsAvailable", "99").param("lowStockThreshold", "5")
                .param("version", "0").param("reason", "Synthetic stale count"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.success").value(false))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message").value("Stock has changed. Reload the page and try again."));
        assertEquals(4, rows.findByHospitalAndBloodType(hospital, BloodType.O_POSITIVE).orElseThrow().getUnitsAvailable());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/admin/inventory-adjustments").session(session))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        // Preserve the retained super-admin fixture's password; exercise its real persisted role/status filter.
        var superSession = new org.springframework.mock.web.MockHttpSession();
        superSession.setAttribute("REDHOPE_CREDENTIAL_VERSION", AuthenticatedAccount.fingerprint(actor.getPassword()));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/admin/inventory-adjustments").session(superSession)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(actor.getEmail()).roles("SUPER_ADMIN")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.containsString("Synthetic stock count")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.containsString("&lt;script&gt;window.t05=true&lt;/script&gt;")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("<script>window.t05=true</script>"))));
        hospitals.toggleHospitalStatus(hospital.getId(), actor);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/hospital/requests").session(session))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.containsString("Existing cases are available for viewing only")));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/hospital/donations").session(session))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/hospital/inventory/update").session(session)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .param("bloodType", "O_POSITIVE").param("unitsAvailable", "99").param("lowStockThreshold", "5")
                .param("version", "1").param("reason", "Synthetic forbidden count"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
}
