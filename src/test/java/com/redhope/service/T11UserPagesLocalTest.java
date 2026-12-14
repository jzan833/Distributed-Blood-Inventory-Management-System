package com.redhope.service;

import com.redhope.RedHopeApplication;
import com.redhope.entity.BloodInventory;
import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.enums.RequestStatus;
import com.redhope.enums.Role;
import com.redhope.repository.BloodInventoryRepository;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** No migrations or mail. Only the committed contention test retains new synthetic fixtures. */
@EnabledIfEnvironmentVariable(named = "REDHOPE_USER_PAGES_VERIFY", matches = "true")
@ActiveProfiles("v2")
@SpringBootTest(classes = RedHopeApplication.class, properties = {
    "spring.flyway.enabled=false", "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=validate",
    "redhope.notifications.worker-enabled=false", "redhope.notifications.workflow-worker-enabled=false"
})
@AutoConfigureMockMvc(printOnlyOnFailure = false, print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@Transactional
class T11UserPagesLocalTest {
    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry properties) {
        String local = "jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
        if (!local.equals(System.getenv("V2_DATABASE_URL"))
                || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST"))
                || !"2525".equals(System.getenv("SPRING_MAIL_PORT"))) {
            throw new IllegalStateException("Use the restricted V2 launcher.");
        }
        properties.add("spring.datasource.url", () -> local);
    }

    @Autowired MockMvc mvc;
    @Autowired PublicDirectoryService directory;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired BloodInventoryRepository stock;
    @Autowired BloodRequestService requests;
    @Autowired DonationService donations;
    @Autowired NotificationOutboxService notifications;
    @Autowired UserOverviewService overview;
    @MockBean JavaMailSender mail;
    @MockBean AccountMailService accountMail;
    private final String suffix = UUID.randomUUID().toString();
    private final String ownerEmail = "owner-" + suffix + "@example.test";
    private final String secondEmail = "second-" + suffix + "@example.test";
    private Long hospitalId;

    private MockHttpSession signupAndLogin(String email) throws Exception {
        String password = UUID.randomUUID().toString();
        mvc.perform(post("/signup").with(csrf()).param("email",email).param("password",password)
                .param("city","Synthetic city").param("fullName","Synthetic user").param("phone","0900000012"))
                .andExpect(redirectedUrl("/login"));
        return (MockHttpSession) mvc.perform(post("/login").with(csrf()).param("email",email).param("password",password))
                .andExpect(redirectedUrl("/user/dashboard")).andReturn().getRequest().getSession(false);
    }

    @Test void privateViewsAndActionsUseTheSignedInOwner() throws Exception {
        var session = signupAndLogin(ownerEmail);
        var other = signupAndLogin(secondEmail);
        User actor = users.findByEmail(ownerEmail).orElseThrow();
        User outsider = users.findByEmail(secondEmail).orElseThrow();
        var facility = new Hospital();
        facility.setName("Synthetic " + suffix);
        facility.setCity("Synthetic city");
        facility.setAddress("Synthetic address");
        facility.setContactEmail("hospital-" + suffix + "@example.test");
        facility.setContactPhone("5550100");
        facility = hospitals.saveAndFlush(facility);
        hospitalId = facility.getId();
        var admin = new User();
        admin.setFullName("Synthetic hospital admin");
        admin.setEmail("admin-" + suffix + "@example.test");
        admin.setPassword("synthetic-unusable-hash");
        admin.setCity("Synthetic city");
        admin.setPhone("5550100");
        admin.setRole(Role.ROLE_HOSPITAL_ADMIN);
        admin.setHospitalId(hospitalId);
        admin = users.saveAndFlush(admin);
        for (BloodType type : BloodType.values()) {
            var row = new BloodInventory();
            row.setHospital(facility);
            row.setBloodType(type);
            row.setUnitsAvailable(3);
            stock.saveAndFlush(row);
        }
        for (String route : List.of("dashboard","request-blood","donate-blood","history","notifications",
                "notification-settings","alert-profile")) {
            mvc.perform(get("/user/" + route).session(session).param("lang","my"))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(content().string(containsString("class=\"u-topbar\"")))
                    .andExpect(content().string(not(containsString(facility.getName()))));
        }
        mvc.perform(post("/user/alert-profile").session(session).with(csrf()).param("bloodType","O_POSITIVE")
                .param("region","Synthetic region")).andExpect(redirectedUrl("/user/alert-profile"));
        assertFalse(notifications.preferences(actor).urgent());
        mvc.perform(post("/user/notification-settings").session(session).with(csrf()).param("reminder","true")
                .param("language","my")).andExpect(redirectedUrl("/user/notification-settings"));
        assertEquals(new NotificationOutboxService.Preferences(false,true,"my"),notifications.preferences(actor));

        // An unlisted ID is rejected even if its account is active.
        assertTrue(hospitals.lockDestination(hospitalId).isEmpty());
        // Bind a transaction-local listing to the synthetic owner for the existing decision checks.
        jdbc.update("""
                INSERT INTO public_facilities (name, city, region, township, address, phone, verification_method,
                    verification_note, verified_by, verified_at, partner_hospital_id, partner_confirmation_note,
                    partner_confirmed_by, partner_confirmed_at, created_by, updated_by, created_at, updated_at)
                VALUES (?, 'City', 'Region', 'Township', 'Road', '5550100', 'DIRECT_FACILITY', 'Rollback only',
                    ?, NOW(), ?, 'Rollback only', ?, NOW(), ?, ?, NOW(), NOW())
                """, "Clinic " + suffix, admin.getId(), hospitalId, admin.getId(), admin.getId(), admin.getId());
        mvc.perform(post("/user/requests").session(session).with(csrf()).param("hospitalId",hospitalId.toString())
                .param("forSelf","true").param("quantity","2").param("urgency","NORMAL").param("bloodType","O_POSITIVE")
                .param("medicalReason","Synthetic <private>").param("neededDate",LocalDate.now().toString())
                .param("contactPhone","0900000012").param("region","Synthetic region")
                .param("departmentOrOrganizationName","Synthetic department").param("departmentContactPhone","01-222222"))
                .andExpect(redirectedUrlPattern("/user/requests/*"));
        mvc.perform(post("/user/donations").session(session).with(csrf()).param("hospitalId",hospitalId.toString())
                .param("preferredDate",LocalDate.now().plusDays(1).toString()).param("preferredTime","09:30")
                .param("healthChecklistPassed","true")).andExpect(redirectedUrlPattern("/user/donations/*"));
        var request = requests.getUserRequests(actor).getFirst();
        var donation = donations.getUserDonations(actor).getFirst();
        for (var kind : List.of(OperationsService.ReportKind.REQUESTS,OperationsService.ReportKind.DONATIONS)) {
            var report = operations.reports(superAdmin(),kind,hospitalId,null,null,null,0);
            assertEquals(1L,report.get("total"));
            var row = (OperationsService.ReportRow)((List<?>)report.get("rows")).getFirst();
            assertEquals(kind == OperationsService.ReportKind.REQUESTS ? request.getId() : donation.getId(),row.id());
        }
        String requestPath = "/user/requests/" + request.getId();
        String visitPath = "/user/donations/" + donation.getId();
        mvc.perform(get(requestPath).session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Synthetic &lt;private&gt;")))
                .andExpect(content().string(containsString("01-222222")));
        mvc.perform(get("/user/history").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString(visitPath))).andExpect(content().string(containsString(requestPath)));
        mvc.perform(get("/user/notification-preview").session(session)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Synthetic &lt;private&gt;"))));
        assertEquals(2, notifications.unreadCount(actor));
        var notice = notifications.preview(actor).getFirst();
        String readPath = "/user/notifications/" + notice.id() + "/read";
        mvc.perform(post(readPath).session(session)).andExpect(status().isForbidden());
        mvc.perform(post(readPath).session(session).with(csrf())).andExpect(redirectedUrl("/user/notifications"));
        assertEquals(1,notifications.unreadCount(actor));
        assertEquals(notice.deliveryState(),notifications.preview(actor).getFirst().deliveryState());

        requests.approveRequest(request.getId(), facility, admin, "Synthetic review");
        mvc.perform(post(requestPath + "/cancel").session(session).with(csrf()).param("reason","Synthetic change"))
                .andExpect(redirectedUrl(requestPath));
        assertEquals(RequestStatus.APPROVED,request.getStatus());
        assertTrue(request.isCancellationRequested());
        assertEquals(2,request.getReservedQuantity());
        requests.cancelRequest(request.getId(),facility,admin,"Synthetic cancellation review");
        assertEquals(3,stock.findLockedStock(facility,BloodType.O_POSITIVE).orElseThrow().getUnitsAvailable());
        donations.proposeAlternative(donation.getId(),facility,admin,LocalDate.now().plusDays(2),
                LocalTime.of(11,0),"Synthetic alternative");
        mvc.perform(get(visitPath).session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString(visitPath + "/accept")));
        mvc.perform(post(visitPath + "/accept").session(session).with(csrf()).param("reason","Synthetic acceptance"))
                .andExpect(redirectedUrl(visitPath));
        assertEquals(donation.getId(),overview.overview(actor).upcoming().getId());
        mvc.perform(get("/user/dashboard").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("11:00")));
        assertEquals(5,notifications.preview(actor).size());
        assertTrue(notifications.unreadCount(actor)>5);
        assertTrue(notifications.inbox(outsider).isEmpty());
        mvc.perform(get("/user/history").session(other)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString(facility.getName()))));
        mvc.perform(get(requestPath).session(other)).andExpect(status().isForbidden());
        mvc.perform(get(visitPath).session(other)).andExpect(status().isForbidden());
        long before = notifications.unreadCount(actor);
        mvc.perform(post("/user/notifications/" + notifications.preview(actor).getFirst().id() + "/read")
                .session(other).with(csrf())).andExpect(status().isForbidden());
        assertEquals(before, notifications.unreadCount(actor));
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(status().is3xxRedirection());
        verifyNoInteractions(mail);
    }

    @Test void regionalDestinationsMatchPublicRecordsAndAcceptPendingApplications() throws Exception {
        var session = signupAndLogin(ownerEmail);
        var actor = users.findByEmail(ownerEmail).orElseThrow();
        var choices = requests.applicationDestinations();
        var published = directory.search(null, null, null, null, null);
        assertTrue(choices.size() >= 12);
        assertEquals(published.stream().filter(f -> !"PARTNER_SUSPENDED".equals(f.displayStatus()))
                .map(PublicDirectoryService.Facility::name).sorted().toList(),
                choices.stream().map(HospitalRepository.Destination::getName).sorted().toList());
        assertTrue(directory.publicFacility(-1).id() > 0);
        for (String city : List.of("Pyin Oo Lwin","Taunggyi","Magway","Bago","Myitkyina","Hpa-An","Sittwe")) {
            var listing = directory.search(null, city, null, null, null).getFirst();
            assertFalse(listing.phone().isBlank());
            assertTrue(listing.sourceUrl().startsWith("https://"));
            mvc.perform(get("/hospitals/" + listing.id())).andExpect(status().isOk())
                    .andExpect(content().string(containsString("tel:" + listing.phone())));
        }
        var selected = choices.stream().filter(h -> h.getName().equals("Bago General Hospital")).findFirst().orElseThrow();
        String id = selected.getId().toString();
        for (String path : List.of("/user/request-blood","/user/donate-blood")) {
            mvc.perform(get(path).session(session)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("Bago General Hospital")))
                    .andExpect(content().string(containsString("Sittwe General Hospital")))
                    .andExpect(content().string(not(containsString("u-hospital-references"))))
                    .andExpect(content().string(not(containsString("form.evidence.notice"))));
        }
        mvc.perform(post("/user/requests").session(session).with(csrf()).param("hospitalId", id)
                .param("forSelf","true").param("quantity","1").param("urgency","NORMAL").param("bloodType","O_POSITIVE")
                .param("medicalReason","Synthetic reason").param("neededDate",LocalDate.now().plusDays(2).toString())
                .param("contactPhone","0900000012").param("region","Synthetic region"))
                .andExpect(redirectedUrlPattern("/user/requests/*"));
        mvc.perform(post("/user/donations").session(session).with(csrf()).param("hospitalId", id)
                .param("preferredDate",LocalDate.now().plusDays(1).toString()).param("preferredTime","09:30")
                .param("healthChecklistPassed","true")).andExpect(redirectedUrlPattern("/user/donations/*"));
        var request = requests.getUserRequests(actor).getFirst();
        var donation = donations.getUserDonations(actor).getFirst();
        assertEquals(selected.getId(), request.getHospital().getId());
        assertEquals(selected.getId(), donation.getHospital().getId());
        assertEquals(RequestStatus.PENDING, request.getStatus());
        assertEquals(com.redhope.enums.DonationStatus.PENDING, donation.getStatus());
        assertEquals(0, request.getReservedQuantity());
        jdbc.update("UPDATE public_facilities SET directory_state='ARCHIVED' WHERE catalogue_id=-9");
        assertTrue(hospitals.lockDestination(selected.getId()).isEmpty());
        assertTrue(requests.applicationDestinations().stream().noneMatch(h -> h.getId().equals(selected.getId())));
        verifyNoInteractions(mail);
    }

    @Test void administratorCanPublishBilingualHospitalWithPhoto() throws Exception {
        User admin = users.findAll().stream().filter(user -> user.getRole() == Role.ROLE_SUPER_ADMIN
                && user.getStatus() == com.redhope.enums.UserStatus.ACTIVE).findFirst().orElseThrow();
        var session = new MockHttpSession();
        session.setAttribute("REDHOPE_CREDENTIAL_VERSION",
                AuthenticatedAccount.fingerprint(admin.getPassword()));
        String name = "Clinic " + suffix;
        byte[] jpeg = getClass().getResourceAsStream("/static/images/hospitals/shan.jpeg").readAllBytes();
        mvc.perform(post("/admin/hospitals").session(session).with(csrf())
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                        .user(admin.getEmail()).roles("SUPER_ADMIN"))
                .param("name", name).param("city", "City").param("address", "Road")
                .param("contactEmail", secondEmail).param("adminEmail", "manager-" + secondEmail)
                .param("contactPhone", "5550101").param("publish","true")
                .param("nameMy","မြန်မာအမည်").param("region","Region").param("regionMy","တိုင်း")
                .param("cityMy","မြို့").param("township","Town").param("townshipMy","မြို့နယ်")
                .param("addressMy","လိပ်စာ").param("photoData",java.util.Base64.getEncoder().encodeToString(jpeg)))
                .andExpect(redirectedUrl("/admin/hospitals"));
        hospitalId = hospitals.findByNameAndCity(name, "City").orElseThrow().getId();
        var facility = directory.search(null,null,"မြန်မာအမည်",null,null).getFirst();
        String photo = "/hospitals/photos/" + hospitalId;
        mvc.perform(get(photo)).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("image/jpeg"));
        mvc.perform(get("/hospitals/" + facility.id()).param("lang","my")).andExpect(status().isOk())
                .andExpect(content().string(containsString(">မြန်မာအမည်</h1>")))
                .andExpect(content().string(containsString("src=\"" + photo + "\"")));
        mvc.perform(get("/hospitals/" + facility.id()).param("lang","en")).andExpect(status().isOk())
                .andExpect(content().string(containsString(">" + name + "</h1>")));
        verifyNoInteractions(mail);
    }

    @Autowired LocationService locations;
    @Autowired SupportService support;
    @Autowired OperationsService operations;
    @Autowired TransferService transfers;
    @Autowired com.redhope.repository.TransferRepository ledger;
    @Autowired org.springframework.transaction.PlatformTransactionManager manager;

    private User superAdmin() {
        return users.findById(jdbc.queryForObject(
                "SELECT id FROM users WHERE role_id='ROLE_SUPER_ADMIN' AND status='ACTIVE'",Long.class)).orElseThrow();
    }

    @Test void savedFacilitiesAndSupportOnMigratedTables() throws Exception {
        signupAndLogin(ownerEmail);
        var owner = users.findByEmail(ownerEmail).orElseThrow();
        var root = superAdmin();
        long site = jdbc.queryForObject("SELECT f.id FROM public_facilities f WHERE " + HospitalRepository.PUBLISHED + " ORDER BY f.id LIMIT 1",Long.class);
        locations.saveFacility(owner,site,true);
        locations.saveFacility(owner,site,true);
        assertEquals(1,locations.saved(owner).size());
        locations.saveFacility(owner,site,false);
        assertTrue(locations.saved(owner).isEmpty());
        long ticket = support.open(owner,SupportService.Topic.REQUEST_DELAY);
        support.reply(root,ticket,"Synthetic reply");
        var notice = notifications.inbox(owner).getFirst();
        assertEquals(ticket,support.responseTicket(owner,notice.sourceId()));
        assertEquals("SUPPORT_REPLY",operations.history(root,null).getFirst().get("operation"));
        support.followUp(owner,ticket,SupportService.FollowUp.NEED_HELP);
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM support_messages WHERE ticket_id=?",Integer.class,ticket));
        assertEquals(1,jdbc.queryForObject("""
                SELECT COUNT(*) FROM admin_activity WHERE operation='SUPPORT_REPLY'
                AND target_id=? AND actor_id=? AND reason='REQUEST_DELAY' AND created_at IS NOT NULL
                """,Integer.class,ticket,root.getId()));
        var last = LocalDate.now().minusMonths(5);
        jdbc.update("UPDATE users SET last_donation_date=? WHERE id=?",last,owner.getId());
        var reminders = new DonationReminderService(jdbc,notifications,true);
        var candidate = new DonationReminderService.Candidate(owner.getId(),last);
        reminders.remind(candidate,LocalDate.now());
        assertEquals(1,notifications.inbox(owner).size());
        notifications.updatePreferences(owner,false,true,"my");
        reminders.remind(candidate,LocalDate.now());
        reminders.remind(candidate,LocalDate.now());
        assertEquals(2,notifications.inbox(owner).size());
        assertEquals(NotificationOutboxService.Kind.REMINDER,notifications.inbox(owner).getFirst().kind());
        verifyNoInteractions(mail);
    }

    private int units(long site) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(units_available),0) FROM blood_inventory WHERE hospital_id=? AND blood_type='O_POSITIVE'",Integer.class,site);
    }

    private User newSite(int available) {
        String key = UUID.randomUUID().toString();
        var h = new Hospital();
        h.setName("Synthetic " + key);
        h.setRegion("Test " + suffix);
        h.setCity("Example");
        h.setAddress("Example");
        h.setContactEmail(key + "@example.test");
        h.setContactPhone("5550100");
        h = hospitals.saveAndFlush(h);
        var row = new BloodInventory();
        row.setHospital(h);
        row.setBloodType(BloodType.O_POSITIVE);
        row.setUnitsAvailable(available);
        stock.saveAndFlush(row);
        var admin = new User();
        admin.setEmail("admin-" + key + "@example.test");
        admin.setFullName("Synthetic admin");
        admin.setCity("Example");
        admin.setPhone("5550100");
        admin.setPassword("synthetic-unusable-hash");
        admin.setRole(Role.ROLE_HOSPITAL_ADMIN);
        admin.setHospitalId(h.getId());
        return users.saveAndFlush(admin);
    }

    private void race(Runnable a, Runnable b) throws Exception {
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var results = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (var action : List.of(a,b)) results.add(pool.submit(() -> {
                barrier.await(10,java.util.concurrent.TimeUnit.SECONDS);
                try { action.run(); return true; }
                catch (IllegalArgumentException rejected) { return false; }
            }));
            assertNotEquals(results.getFirst().get(),results.getLast().get());
        }
    }

    @Test
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void committedContentionAndReportTotals() throws Exception {
        var sender = newSite(3);
        var receiver = newSite(0);
        long site = sender.getHospitalId();
        String from = sender.getEmail(), to = receiver.getEmail();
        for (int i=0; i<2; i++) transfers.request(to,site,BloodType.O_POSITIVE,2);
        var ids = ledger.list(site);
        race(() -> transfers.act(from,ids.getFirst().id(),0,TransferService.Action.APPROVE,null,null,null),
             () -> transfers.act(from,ids.getLast().id(),0,TransferService.Action.APPROVE,null,null,null));
        assertEquals(1,units(site));
        var rows = ledger.list(site);
        assertEquals(1,rows.stream().filter(t -> t.state().equals("REQUESTED")).count());
        long id = rows.stream().filter(t -> t.state().equals("APPROVED")).findFirst().orElseThrow().id();
        transfers.act(from,id,1,TransferService.Action.SHIP,null,null,null);
        Runnable receive = () -> transfers.act(to,id,2,TransferService.Action.RECEIVE,2,null,null);
        race(receive,receive);
        assertEquals(2,units(receiver.getHospitalId()));
        assertEquals(1,units(site));
        assertEquals(4,ledger.history(site).stream()
                .filter(e -> ((Number)e.get("transfer_id")).longValue()==id).count());
        var root = superAdmin();
        var kind = OperationsService.ReportKind.TRANSFERS;
        String region = "Test " + suffix;
        for (Long filter : java.util.Arrays.asList(null,site,receiver.getHospitalId())) {
            var report = operations.reports(root,kind,filter,region,LocalDate.now().minusDays(1),LocalDate.now().plusDays(1),0);
            assertEquals(2L,report.get("total"));
            assertEquals(2,((List<?>)report.get("rows")).size());
        }
        assertEquals(0L,operations.reports(root,kind,site,"missing",null,null,0).get("total"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> operations.reports(sender,kind,site,null,null,null,0));
        transfers.request(to,site,BloodType.O_POSITIVE,1);
        long cancelled = ledger.list(site).getFirst().id();
        transfers.act(from,cancelled,0,TransferService.Action.APPROVE,null,null,null);
        transfers.act(to,cancelled,1,TransferService.Action.CANCEL,null,null,null);
        assertEquals(0,units(site));
        transfers.act(from,cancelled,2,TransferService.Action.CONFIRM_CANCEL,null,null,"Not shipped");
        assertEquals(1,units(site));
        transfers.act(to,id,3,TransferService.Action.REPORT,1,null,"Count mismatch");
        assertEquals(2,units(receiver.getHospitalId()));
        long destination = receiver.getHospitalId();
        transfers.act(from,id,4,TransferService.Action.REVIEW,null,destination,"Recount");
        assertThrows(IllegalArgumentException.class,
                () -> transfers.act(to,id,5,TransferService.Action.ADJUST,-1,null,"Too early"));
        transfers.act(to,id,5,TransferService.Action.REVIEW,null,destination,"Agreed");
        transfers.act(to,id,6,TransferService.Action.ADJUST,-1,null,"Verified recount");
        assertEquals(1,units(destination));
        assertEquals(1,units(site));
        assertEquals(3L,operations.reports(root,kind,site,region,null,null,0).get("total"));
        verifyNoInteractions(mail);
    }

    @Test
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void competingTransfersRollbackOnExistingSites() throws Exception {
        var ids = jdbc.queryForList("""
            SELECT h.id FROM hospitals h JOIN users u ON u.hospital_id=h.id
            WHERE h.status='ACTIVE' AND u.status='ACTIVE' AND u.role_id='ROLE_HOSPITAL_ADMIN'
            GROUP BY h.id ORDER BY h.id LIMIT 2
            """,Long.class);
        assertEquals(2,ids.size());
        long sender = ids.get(0), receiver = ids.get(1);
        String lookup = "SELECT email FROM users WHERE hospital_id=? AND role_id='ROLE_HOSPITAL_ADMIN' AND status='ACTIVE' ORDER BY id LIMIT 1";
        var send = jdbc.queryForObject(lookup,String.class,sender);
        var receive = jdbc.queryForObject(lookup,String.class,receiver);
        int before = units(sender), after = units(receiver);
        int count = ledger.list(sender).size();
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var tx = new org.springframework.transaction.support.TransactionTemplate(manager);
        tx.setTimeout(25);
        java.util.concurrent.Callable<Void> work = () -> tx.execute(status -> {
            status.setRollbackOnly();
            try { barrier.await(10,java.util.concurrent.TimeUnit.SECONDS); }
            catch(Exception e) { throw new IllegalStateException(e); }
            transfers.request(receive,sender,BloodType.O_POSITIVE,1);
            var transfer = ledger.list(sender).getFirst();
            assertEquals(receiver,transfer.receiver());
            if (before == 0) {
                var h = hospitals.findById(sender).orElseThrow();
                var row = stock.findLockedStock(h,BloodType.O_POSITIVE).orElseGet(BloodInventory::new);
                row.setHospital(h);
                row.setBloodType(BloodType.O_POSITIVE);
                row.setUnitsAvailable(1);
                stock.saveAndFlush(row);
            }
            long id = transfer.id();
            transfers.act(send,id,0,TransferService.Action.APPROVE,null,null,null);
            assertEquals(Math.max(1,before)-1,units(sender));
            transfers.act(send,id,1,TransferService.Action.SHIP,null,null,null);
            transfers.act(receive,id,2,TransferService.Action.RECEIVE,1,null,null);
            assertEquals(after+1,units(receiver));
            assertEquals("RECEIVED",ledger.lock(id,sender).state());
            assertEquals(count+1L,operations.reports(superAdmin(),OperationsService.ReportKind.TRANSFERS,
                    sender,null,null,null,0).get("total"));
            return null;
        });
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = pool.submit(work);
            var second = pool.submit(work);
            first.get();
            second.get();
        }
        assertEquals(before,units(sender));
        assertEquals(after,units(receiver));
        assertEquals(count,ledger.list(sender).size());
    }

    @AfterTransaction void fixturesWereRolledBack() {
        assertFalse(users.existsByEmail(ownerEmail));
        assertFalse(users.existsByEmail(secondEmail));
        if (hospitalId != null) assertFalse(hospitals.existsById(hospitalId));
    }
}
