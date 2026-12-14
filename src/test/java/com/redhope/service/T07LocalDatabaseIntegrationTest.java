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

/** Dedicated retained synthetic target only. Never connects or sends mail by default. */
@EnabledIfEnvironmentVariable(named = "REDHOPE_T07_VERIFY", matches = "true")
@SpringBootTest(classes = RedHopeApplication.class, properties = "redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
class T07LocalDatabaseIntegrationTest {
    static final String URL = "jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry r) {
        if (!URL.equals(System.getenv("V2_DATABASE_URL")) || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST")) ||
                !"2525".equals(System.getenv("SPRING_MAIL_PORT"))) throw new IllegalStateException("T07 isolated database/Sandbox configuration required");
        r.add("spring.datasource.url", () -> URL);
        r.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        r.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
        r.add("spring.flyway.enabled", () -> false); r.add("spring.sql.init.mode", () -> "never");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        r.add("redhope.requests.synthetic-evidence-enabled", () -> true);
    }
    @Autowired RequestEvidenceService evidence;
    @Autowired BloodRequestService requests;
    @Autowired BloodRequestRepository requestRows;
    @Autowired RequestEvidenceRepository files;
    @Autowired HospitalRepository hospitals;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @MockBean AccountMailService accountMail;
    @MockBean NotificationService notifications;

    record Fixture(User owner, User admin, BloodRequest request) {}
    Fixture fixture() {
        String suffix = UUID.randomUUID().toString();
        Hospital h = new Hospital(); h.setName("T07 Synthetic " + suffix); h.setCity("Synthetic City");
        h.setAddress("Synthetic Address"); h.setContactEmail("synthetic@example.test"); h.setContactPhone("5550100");
        h = hospitals.saveAndFlush(h);
        User owner = createUser(Role.ROLE_USER, null);
        User admin = createUser(Role.ROLE_HOSPITAL_ADMIN, h.getId());
        var dto = new BloodRequestDTO(); dto.setHospitalId(h.getId()); dto.setQuantity(1); dto.setBloodType("O_POSITIVE");
        dto.setUrgency("NORMAL"); dto.setRegion("Synthetic Region"); dto.setNeededDate(LocalDate.now().plusDays(1));
        dto.setContactPhone("5550100"); dto.setMedicalReason("Synthetic test only");
        return new Fixture(owner, admin, requests.createBloodRequest(dto, owner));
    }
    User createUser(Role role, Long hospitalId) {
        User u = new User(); u.setEmail("t07-" + UUID.randomUUID() + "@example.test"); u.setFullName("T07 Synthetic User");
        u.setPhone("5550100"); u.setCity("Synthetic City"); u.setPassword("synthetic-unusable-password-hash");
        u.setBloodType(BloodType.O_POSITIVE); u.setRole(role); u.setHospitalId(hospitalId); return users.saveAndFlush(u);
    }
    MockMultipartFile sample() { return new MockMultipartFile("file", RequestEvidenceService.FILE_NAME, "text/plain", RequestEvidenceService.fixtureBytes()); }
    MockHttpSession session(User u) {
        var session = new MockHttpSession(); session.setAttribute("REDHOPE_CREDENTIAL_VERSION", AuthenticatedAccount.fingerprint(u.getPassword())); return session;
    }
    @Test void persistencePrivateDownloadsAndSyntheticRemovalRetainRequestAndHistory() throws Exception {
        var f = fixture(); Long id = f.request().getId(); String base = "/user/requests/" + id;
        mvc.perform(multipart(base + "/evidence/upload").file(sample()).session(session(f.owner())).with(user(f.owner().getEmail()).roles("USER")).with(csrf()))
                .andExpect(redirectedUrl(base));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM request_evidence WHERE request_id=?", Integer.class, id));
        assertArrayEquals(RequestEvidenceService.fixtureBytes(), evidence.download(id, f.admin()));
        mvc.perform(get(base).session(session(f.owner())).with(user(f.owner().getEmail()).roles("USER")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString(base + "/evidence/file")));
        mvc.perform(get("/hospital/requests/" + id + "/evidence/file").session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN")))
                .andExpect(status().isOk()).andExpect(content().bytes(RequestEvidenceService.fixtureBytes()));
        User outsider = createUser(Role.ROLE_USER, null);
        mvc.perform(get(base + "/evidence/file").session(session(outsider)).with(user(outsider.getEmail()).roles("USER"))).andExpect(status().isForbidden());
        var other = fixture();
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> evidence.download(id, other.admin()));
        mvc.perform(post(base + "/evidence/delete").session(session(f.owner())).with(user(f.owner().getEmail()).roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(post(base + "/evidence/delete").session(session(f.owner())).with(user(f.owner().getEmail()).roles("USER")).with(csrf())).andExpect(redirectedUrl(base));
        assertFalse(files.findByRequestId(id).isPresent()); assertFalse(requestRows.findById(id).orElseThrow().isSyntheticEvidence());
        assertEquals(3, requests.getTimeline(id, f.owner()).size());
        mvc.perform(get(base + "/evidence/file").session(session(f.owner())).with(user(f.owner().getEmail()).roles("USER"))).andExpect(status().isNotFound());
    }
    @Test void rollbackDoesNotLeaveBlobMarkerOrTimeline() {
        var f = fixture(); Long id = f.request().getId();
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            evidence.upload(id, f.owner(), sample()); throw new IllegalStateException("Synthetic rollback");
        }));
        assertFalse(files.findByRequestId(id).isPresent()); assertFalse(requestRows.findById(id).orElseThrow().isSyntheticEvidence());
        assertEquals(1, requests.getTimeline(id, f.owner()).size());
        evidence.upload(id, f.owner(), sample());
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            evidence.deleteSynthetic(id, f.owner()); throw new IllegalStateException("Synthetic rollback");
        }));
        assertArrayEquals(RequestEvidenceService.fixtureBytes(), evidence.download(id, f.owner()));
        assertTrue(requestRows.findById(id).orElseThrow().isSyntheticEvidence()); assertEquals(2, requests.getTimeline(id, f.owner()).size());
    }
    @Test void invalidAndDuplicateUploadsDoNotOverwriteAndDatabaseRejectsOversize() {
        var f = fixture(); Long id = f.request().getId();
        assertThrows(IllegalArgumentException.class, () -> evidence.upload(id, f.owner(), new MockMultipartFile("file", RequestEvidenceService.FILE_NAME, "text/plain", "not the fixture".getBytes())));
        assertFalse(files.findByRequestId(id).isPresent());
        evidence.upload(id, f.owner(), sample());
        assertThrows(IllegalArgumentException.class, () -> evidence.upload(id, f.owner(), sample()));
        assertArrayEquals(RequestEvidenceService.fixtureBytes(), evidence.download(id, f.owner()));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("UPDATE request_evidence SET content=? WHERE request_id=?", new byte[4097], id));
        assertArrayEquals(RequestEvidenceService.fixtureBytes(), evidence.download(id, f.owner()));
    }
}
