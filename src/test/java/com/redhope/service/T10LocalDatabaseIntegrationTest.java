package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.redhope.RedHopeApplication;
import com.redhope.dto.request.UrgentNeedForm;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicit opt-in, retained synthetic fixtures on the already authorized V2 target. No default connections. */
@EnabledIfEnvironmentVariable(named="REDHOPE_T10_VERIFY",matches="true")
@SpringBootTest(classes=RedHopeApplication.class,properties="redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
class T10LocalDatabaseIntegrationTest {
    static final String URL="jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry r) {
        if(!URL.equals(System.getenv("V2_DATABASE_URL")) || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST")) || !"2525".equals(System.getenv("SPRING_MAIL_PORT")))
            throw new IllegalStateException("Isolated authorized V2 database and Sandbox configuration required.");
        r.add("spring.datasource.url",()->URL);r.add("spring.datasource.username",()->System.getenv("V2_DATABASE_USER"));r.add("spring.datasource.password",()->System.getenv("V2_DATABASE_PASSWORD"));
        r.add("spring.flyway.enabled",()->false);r.add("spring.sql.init.mode",()->"never");r.add("spring.jpa.hibernate.ddl-auto",()->"validate");
    }
    @Autowired UrgentNeedService needs;
    @Autowired NotificationOutboxService outbox;
    @Autowired NotificationDeliveryService delivery;
    @Autowired NotificationWorker worker;
    @Autowired NotificationEmailRenderer renderer;
    @Autowired LocationService locations;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @MockBean JavaMailSender mail;
    record Fixture(Hospital hospital,User admin,User donor) {}
    Fixture fixture() {
        String suffix=UUID.randomUUID().toString();Hospital h=new Hospital();h.setName("T10 Synthetic "+suffix);h.setCity("Legacy city");h.setRegion("T10 region "+suffix);h.setTownship("Township A");h.setAddress("Synthetic address");h.setContactPhone("5550100");h.setContactEmail("synthetic@example.test");h=hospitals.saveAndFlush(h);
        User admin=account(Role.ROLE_HOSPITAL_ADMIN,h.getId(),h.getRegion(),"Township A",BloodType.O_POSITIVE);
        User donor=account(Role.ROLE_USER,null,h.getRegion(),"Township A",BloodType.O_POSITIVE);outbox.updatePreferences(donor,true,false,"en");
        return new Fixture(h,admin,donor);
    }
    User account(Role role,Long hospital,String region,String township,BloodType type) {
        User u=new User();u.setEmail("t10-"+UUID.randomUUID()+"@example.test");u.setFullName("T10 Synthetic User");u.setPassword("synthetic-unusable-password-hash");u.setPhone("5550100");u.setCity("Legacy city");u.setRegion(region);u.setTownship(township);u.setBloodType(type);u.setRole(role);u.setHospitalId(hospital);return users.saveAndFlush(u);
    }
    UrgentNeedForm form(String scope) {
        var form=new UrgentNeedForm();form.setBloodType(BloodType.O_POSITIVE);form.setQuantity(3);form.setNeededDate(LocalDate.now().plusDays(1));form.setMessage("Synthetic public blood need");form.setScope(scope);return form;
    }
    long draft(Fixture f,String scope) { return needs.draft(form(scope),f.admin()); }
    long notification(User user,long need) { return jdbc.queryForObject("SELECT MAX(id) FROM notifications WHERE recipient_id=? AND kind='URGENT' AND source_id=?",Long.class,user.getId(),need); }
    int count(long need) { return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE kind='URGENT' AND source_id=?",Integer.class,need); }
    String state(long notification) { return jdbc.queryForObject("SELECT delivery_state FROM notifications WHERE id=?",String.class,notification); }
    MockHttpSession session(User user) { var s=new MockHttpSession();s.setAttribute("REDHOPE_CREDENTIAL_VERSION",AuthenticatedAccount.fingerprint(user.getPassword()));return s; }
    @Test void exactMatchingConsentUnknownBloodAndRegionQualifiedTownship() {
        var f=fixture();String region=f.hospital().getRegion();
        User otherTown=account(Role.ROLE_USER,null,region,"Township B",BloodType.O_POSITIVE);
        User wrongRegion=account(Role.ROLE_USER,null,"Different "+region,"Township A",BloodType.O_POSITIVE);
        User wrongType=account(Role.ROLE_USER,null,region,"Township A",BloodType.O_NEGATIVE);
        User unknown=account(Role.ROLE_USER,null,region,"Township A",null);
        User noConsent=account(Role.ROLE_USER,null,region,"Township A",BloodType.O_POSITIVE);
        User missing=account(Role.ROLE_USER,null,null,null,BloodType.O_POSITIVE);
        User banned=account(Role.ROLE_USER,null,region,"Township A",BloodType.O_POSITIVE);
        for(User u:List.of(otherTown,wrongRegion,wrongType,unknown,missing,banned)) outbox.updatePreferences(u,true,false,"en");
        jdbc.update("UPDATE users SET status='BANNED' WHERE id=?",banned.getId());
        long town=draft(f,"TOWNSHIP");needs.publish(town,f.admin());assertEquals(1,count(town));assertTrue(notification(f.donor(),town)>0);
        long reg=draft(f,"REGION");needs.publish(reg,f.admin());assertEquals(2,count(reg));assertTrue(notification(otherTown,reg)>0);
        assertTrue(outbox.inbox(noConsent).isEmpty());assertTrue(outbox.inbox(unknown).isEmpty());
        assertEquals(2,needs.matching(f.donor()).size());assertTrue(needs.matching(noConsent).isEmpty());
    }
    @Test void sourceRollbackRestoresDraftAndLeavesNoWebsiteOrEmailWork() {
        var f=fixture();long id=draft(f,"REGION");
        assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{needs.publish(id,f.admin());throw new IllegalStateException("Synthetic rollback");}));
        assertEquals("DRAFT",needs.review(id,f.admin()).state());assertEquals(0,count(id));verifyNoInteractions(mail);
        needs.publish(id,f.admin());var n=needs.publicNeed(id);assertEquals(n.publishedAt().plusHours(24),n.expiresAt());assertEquals(1,count(id));
    }
    List<Boolean> race(Callable<Boolean> first,Callable<Boolean> second) throws Exception {
        var ready=new CountDownLatch(2);var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results=new ArrayList<>();
            for(var work:List.of(first,second)) results.add(pool.submit(()->{ready.countDown();if(!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");return work.call();}));
            assertTrue(ready.await(10,TimeUnit.SECONDS));start.countDown();return List.of(results.get(0).get(25,TimeUnit.SECONDS),results.get(1).get(25,TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }
    @Test void concurrentPublishFreshInstanceAndConcurrentResendHaveDurableDeduplication() throws Exception {
        var f=fixture();long id=draft(f,"REGION");
        race(()->{needs.publish(id,f.admin());return true;},()->{needs.publish(id,f.admin());return true;});assertEquals(1,count(id));
        // A newly constructed instance has no in-memory publication/recipient state.
        var fresh=new UrgentNeedService(jdbc,users,hospitals,outbox);
        new TransactionTemplate(transactions).executeWithoutResult(tx->fresh.publish(id,f.admin()));assertEquals(1,count(id));
        assertThrows(IllegalArgumentException.class,()->needs.resend(id,f.admin()));
        jdbc.update("UPDATE urgent_needs SET last_sent_at=? WHERE id=?",LocalDateTime.now().minusHours(6).minusSeconds(1),id);
        Callable<Boolean> resend=()->{try { needs.resend(id,f.admin());return true; }catch(IllegalArgumentException expected){return false;}};
        assertEquals(1,race(resend,resend).stream().filter(Boolean::booleanValue).count());assertEquals(2,count(id));assertEquals(2,needs.publicNeed(id).sendSequence());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(DISTINCT event_key) FROM notifications WHERE kind='URGENT' AND source_id=?",Integer.class,id));
    }
    @Test void expiryCloseAndConsentWithdrawalKeepLinksButSuppressPendingEmails() throws Exception {
        var f=fixture();long expired=draft(f,"REGION");needs.publish(expired,f.admin());long email=notification(f.donor(),expired);
        jdbc.update("UPDATE urgent_needs SET expires_at=? WHERE id=?",LocalDateTime.now().minusSeconds(1),expired);
        assertTrue(needs.active().stream().noneMatch(n->n.id()==expired));assertNull(delivery.claim(email));assertEquals("SUPPRESSED",state(email));
        assertThrows(IllegalArgumentException.class,()->needs.resend(expired,f.admin()));
        mvc.perform(get("/urgent-needs/"+expired)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("EXPIRED")));
        long closed=draft(f,"REGION");needs.publish(closed,f.admin());needs.close(closed,f.admin());assertEquals("SUPPRESSED",state(notification(f.donor(),closed)));
        mvc.perform(get("/urgent-needs/"+closed)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("CLOSED")));
        needs.publish(closed,f.admin());assertEquals("CLOSED",needs.publicNeed(closed).state());
        long opted=draft(f,"REGION");needs.publish(opted,f.admin());outbox.updatePreferences(f.donor(),false,false,"en");
        assertEquals("SUPPRESSED",state(notification(f.donor(),opted)));assertNull(delivery.claim(notification(f.donor(),opted)));assertTrue(needs.matching(f.donor()).isEmpty());
    }
    @Test void failedSmtpDoesNotHidePublicationAndAuthorizedRetryRemainsObservable() {
        var f=fixture();long id=draft(f,"REGION");needs.publish(id,f.admin());long notification=notification(f.donor(),id);
        reset(mail);when(mail.createMimeMessage()).thenAnswer(inv->new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties())));
        doThrow(new org.springframework.mail.MailSendException("Synthetic failure")).when(mail).send(any(jakarta.mail.internet.MimeMessage.class));
        worker.deliver(notification);assertEquals("UNKNOWN",state(notification));assertEquals("PUBLISHED",needs.publicNeed(id).statusAt(needs.now()));assertEquals(1,outbox.inbox(f.donor()).size());
        User operator=users.findAll().stream().filter(u->u.getRole()==Role.ROLE_SUPER_ADMIN).findFirst().orElseThrow();
        assertTrue(outbox.problems(operator).stream().anyMatch(d->d.id()==notification));outbox.retry(notification,operator,"Synthetic T10 retry verification");assertEquals("PENDING",state(notification));
        var item=outbox.inbox(f.donor()).get(0);assertEquals("/urgent-needs/"+id,item.path());
        for(String language:List.of("en","my")) {
            var localized=new NotificationOutboxService.Item(item.id(),item.kind(),item.sourceId(),item.status(),item.phone(),language,item.createdAt(),null,item.deliveryState());
            var email=renderer.render(localized);assertTrue(email.html().contains(item.path()));assertTrue(email.text().contains("/user/notification-settings"));assertFalse(email.html().contains("Synthetic public blood need"));
        }
    }
    @Test void queuedEmailRechecksUnknownTypeLocationAndCurrentConsent() {
        var f=fixture();long id=draft(f,"TOWNSHIP");needs.publish(id,f.admin());
        locations.donor(f.donor(),"",f.hospital().getRegion(),"Township A");assertNull(delivery.claim(notification(f.donor(),id)));assertEquals("SUPPRESSED",state(notification(f.donor(),id)));
        locations.donor(f.donor(),"O_POSITIVE",f.hospital().getRegion(),"Township A");long another=draft(f,"TOWNSHIP");needs.publish(another,f.admin());
        locations.donor(f.donor(),"O_POSITIVE",f.hospital().getRegion(),"Township B");assertNull(delivery.claim(notification(f.donor(),another)));
    }
    @Test void legacyRequestIdsCannotCollideWithNewAnnouncementIds() {
        var f=fixture();long id=draft(f,"REGION");needs.publish(id,f.admin());long publicationEmail=notification(f.donor(),id);
        jdbc.update("INSERT INTO notifications (recipient_id,event_key,kind,source_id,status_code,language,created_at) VALUES (?,?,'URGENT',?,'PUBLISHED','en',?)",f.donor().getId(),"legacy-urgent:"+id,id,LocalDateTime.now());
        var item=outbox.inbox(f.donor()).get(0);assertEquals("LEGACY_RETIRED",item.status());assertEquals("/urgent-needs",item.path());
        assertNull(delivery.claim(item.id()));assertEquals("SUPPRESSED",state(item.id()));
        assertEquals("PENDING",state(publicationEmail));
    }
    @Test void onlySuperAdminEditsHospitalLocationAndDonorProfileDoesNotImplyConsent() throws Exception {
        var f=fixture();assertThrows(org.springframework.security.access.AccessDeniedException.class,()->locations.hospital(f.admin(),f.hospital().getId(),"Region","Township"));
        User operator=users.findAll().stream().filter(u->u.getRole()==Role.ROLE_SUPER_ADMIN).findFirst().orElseThrow();
        String newRegion="Checked "+UUID.randomUUID();
        mvc.perform(post("/admin/hospitals/"+f.hospital().getId()+"/location").session(session(operator)).with(user(operator.getEmail()).roles("SUPER_ADMIN")).with(csrf()).param("region",newRegion).param("township","Checked township")).andExpect(status().is3xxRedirection());
        assertEquals(newRegion,hospitals.findById(f.hospital().getId()).orElseThrow().getRegion());
        assertEquals(1,locations.search(newRegion,"Checked township").size());
        User donor=account(Role.ROLE_USER,null,null,null,null);locations.donor(donor,"O_POSITIVE",newRegion,"Checked township");assertFalse(outbox.preferences(donor).urgent());
        assertThrows(IllegalArgumentException.class,()->locations.donor(donor,"O_POSITIVE","","Township"));
        assertThrows(IllegalArgumentException.class,()->locations.donor(donor,"INVALID",newRegion,"Township"));
        mvc.perform(get("/admin/hospitals/"+f.hospital().getId()+"/location").session(session(operator)).with(user(operator.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/admin/users").session(session(operator)).with(user(operator.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isOk());
    }
    @Test void ownershipSuspensionDraftPrivacyAndCustomValidity() throws Exception {
        var f=fixture();var other=fixture();var form=form("REGION");form.setValidityHours(48);long id=needs.draft(form,f.admin());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->needs.publicNeed(id));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->needs.publish(id,other.admin()));
        mvc.perform(get("/urgent-needs/"+id)).andExpect(status().isNotFound());
        needs.publish(id,f.admin());assertEquals(needs.publicNeed(id).publishedAt().plusHours(48),needs.publicNeed(id).expiresAt());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->needs.close(id,other.admin()));
        jdbc.update("UPDATE hospitals SET status='SUSPENDED' WHERE id=?",f.hospital().getId());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->needs.resend(id,f.admin()));
        assertTrue(needs.active().stream().noneMatch(n->n.id()==id));assertNull(delivery.claim(notification(f.donor(),id)));
    }
    @Test void publicationRechecksHospitalStateAlreadyLoadedInPersistenceContext() {
        var f=fixture();long id=draft(f,"REGION");var pool=Executors.newSingleThreadExecutor();
        try {
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
                assertEquals(HospitalStatus.ACTIVE,hospitals.findById(f.hospital().getId()).orElseThrow().getStatus());
                try { pool.submit(()->new TransactionTemplate(transactions).executeWithoutResult(other->jdbc.update("UPDATE hospitals SET status='SUSPENDED' WHERE id=?",f.hospital().getId()))).get(10,TimeUnit.SECONDS); }
                catch(Exception ex) { throw new IllegalStateException("Synthetic concurrent suspension did not complete",ex); }
                needs.publish(id,f.admin());
            }));assertEquals(0,count(id));
        } finally { pool.shutdownNow(); }
    }
    @Test void renderedReviewPublicHomeDirectoryProfileAndEscaping() throws Exception {
        var f=fixture();var form=form("TOWNSHIP");String payload="<img src=x onerror=alert(123)>";form.setMessage(payload);long id=needs.draft(form,f.admin());
        mvc.perform(get("/hospital/urgent-needs/"+id+"/review").session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("/hospital/urgent-needs/"+id+"/publish"))).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(payload))));
        mvc.perform(get("/hospital/urgent-needs/new").session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isOk());
        needs.publish(id,f.admin());
        for(String path:List.of("/","/redhope","/urgent-needs","/urgent-needs/"+id)) mvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(payload))));
        mvc.perform(get("/hospital/urgent-needs").session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/hospitals").param("region",f.hospital().getRegion()).param("township","Township A")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(f.hospital().getName()))));
        mvc.perform(get("/hospitals").param("region","Nonexistent "+UUID.randomUUID())).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("p-empty")));
        locations.donor(f.donor(),"",f.hospital().getRegion(),"Township A");
        mvc.perform(get("/user/alert-profile").session(session(f.donor())).with(user(f.donor().getEmail()).roles("USER"))).andExpect(status().isOk());
        mvc.perform(get("/user/dashboard").session(session(f.donor())).with(user(f.donor().getEmail()).roles("USER"))).andExpect(status().isOk());
        assertTrue(needs.matching(f.donor()).isEmpty());assertEquals(1,locations.search(f.hospital().getRegion(),"Township A").size());
    }
    @Test @EnabledIfEnvironmentVariable(named="REDHOPE_T10_SANDBOX",matches="true")
    void applicationWorkerSubmitsSyntheticBilingualUrgentEmailsToSandbox() throws Exception {
        var f=fixture();var smtp=new org.springframework.mail.javamail.JavaMailSenderImpl();smtp.setHost("sandbox.smtp.mailtrap.io");smtp.setPort(2525);smtp.setUsername(System.getenv("SPRING_MAIL_USERNAME"));smtp.setPassword(System.getenv("SPRING_MAIL_PASSWORD"));
        var props=smtp.getJavaMailProperties();props.setProperty("mail.smtp.auth","true");props.setProperty("mail.smtp.starttls.enable","true");props.setProperty("mail.smtp.starttls.required","true");props.setProperty("mail.smtp.connectiontimeout","5000");props.setProperty("mail.smtp.timeout","5000");props.setProperty("mail.smtp.writetimeout","5000");
        var realWorker=new NotificationWorker(jdbc,delivery,renderer,smtp,"synthetic@example.test","Redhope",false);
        for(String language:List.of("en","my")) {
            outbox.updatePreferences(f.donor(),true,false,language);long id=draft(f,"REGION");needs.publish(id,f.admin());long notification=notification(f.donor(),id);
            realWorker.deliver(notification);assertEquals("SENT",state(notification));System.out.println("T10 Sandbox SMTP accepted synthetic urgent notification ID "+notification+" language "+language);
            if(language.equals("en")) Thread.sleep(11000); // Sandbox test pacing only, not product resend policy.
        }
    }
}
