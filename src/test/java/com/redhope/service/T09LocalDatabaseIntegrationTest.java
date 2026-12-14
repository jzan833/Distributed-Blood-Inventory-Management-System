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
import org.springframework.mail.javamail.JavaMailSender;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.Session;
import java.util.*;

/** Dedicated retained synthetic target only. Never connects or sends mail by default. */
@EnabledIfEnvironmentVariable(named = "REDHOPE_T09_VERIFY", matches = "true")
@SpringBootTest(classes = RedHopeApplication.class, properties = "redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("v2")
class T09LocalDatabaseIntegrationTest {
    static final String URL = "jdbc:mariadb://127.0.0.1:13306/redhope_t09_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry r) {
        if (!URL.equals(System.getenv("V2_DATABASE_URL")) || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST")) ||
                !"2525".equals(System.getenv("SPRING_MAIL_PORT"))) throw new IllegalStateException("T09 isolated database/Sandbox configuration required");
        r.add("spring.datasource.url", () -> URL);
        r.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        r.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
        r.add("spring.flyway.enabled", () -> true); r.add("spring.sql.init.mode", () -> "never");
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }
    @Autowired NotificationOutboxService outbox;
    @Autowired NotificationDeliveryService delivery;
    @Autowired NotificationWorker worker;
    @Autowired NotificationEmailRenderer renderer;
    @Autowired AccountMailService accountMail;
    @Autowired AccountMailQueue accountQueue;
    @Autowired AccountMailWorker accountWorker;
    @Autowired AccountActionTokenService tokens;
    @Autowired OperatorAccountService operator;
    @Autowired PasswordResetService passwords;
    @Autowired BloodRequestService requests;
    @Autowired DonationService donations;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired BloodInventoryRepository stock;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @MockBean JavaMailSender mail;

    record Fixture(User user,User admin,Hospital hospital) {}
    Fixture fixture() {
        String suffix=UUID.randomUUID().toString(); Hospital h=new Hospital();
        h.setName("T09 Synthetic "+suffix);h.setCity("Synthetic City");h.setAddress("Synthetic Address");
        h.setContactEmail("synthetic@example.test");h.setContactPhone("5550100");h=hospitals.saveAndFlush(h);
        User u=createUser(Role.ROLE_USER,null);User admin=createUser(Role.ROLE_HOSPITAL_ADMIN,h.getId());
        BloodInventory row=new BloodInventory();row.setHospital(h);row.setBloodType(BloodType.O_POSITIVE);row.setUnitsAvailable(5);stock.saveAndFlush(row);
        return new Fixture(u,admin,h);
    }
    User createUser(Role role,Long hospital) {
        User u=new User();u.setEmail("t09-"+UUID.randomUUID()+"@example.test");u.setFullName("T09 Synthetic User");u.setPhone("5550100");
        u.setCity("Synthetic City");u.setBloodType(BloodType.O_POSITIVE);u.setRole(role);u.setHospitalId(hospital);u.setPassword("synthetic-unusable-password-hash");return users.saveAndFlush(u);
    }
    User superAdmin() {
        return users.findAll().stream().filter(u->u.getRole()==Role.ROLE_SUPER_ADMIN).findFirst().orElseGet(()->createUser(Role.ROLE_SUPER_ADMIN,null));
    }
    BloodRequest request(Fixture f) {
        var dto=new BloodRequestDTO();dto.setHospitalId(f.hospital().getId());dto.setQuantity(1);dto.setBloodType("O_POSITIVE");
        dto.setUrgency("NORMAL");dto.setRegion("Synthetic Region");dto.setNeededDate(LocalDate.now().plusDays(1));dto.setContactPhone("5550100");dto.setMedicalReason("PRIVATE_MEDICAL_REASON");
        return requests.createBloodRequest(dto,f.user());
    }
    void enqueue(User u,String key,NotificationOutboxService.Kind kind,long source,String status) {
        new TransactionTemplate(transactions).executeWithoutResult(tx->outbox.enqueue(u.getId(),key,kind,source,status,"5550100"));
    }
    long last(User u) { return jdbc.queryForObject("SELECT MAX(id) FROM notifications WHERE recipient_id=?",Long.class,u.getId()); }
    String state(long id) { return jdbc.queryForObject("SELECT delivery_state FROM notifications WHERE id=?",String.class,id); }
    MockHttpSession session(User u) { var s=new MockHttpSession();s.setAttribute("REDHOPE_CREDENTIAL_VERSION",AuthenticatedAccount.fingerprint(u.getPassword()));return s; }
    void successfulMail() {
        reset(mail);when(mail.createMimeMessage()).thenAnswer(inv->new MimeMessage(Session.getInstance(new Properties())));
    }
    @Test void sourceWorkflowsQueueAtomicallyAndRollbackSuppressesWebsiteAndEmail() {
        var f=fixture();successfulMail();var r=request(f);long first=last(f.user());
        assertEquals("PENDING",state(first));verifyNoInteractions(mail);
        assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
            requests.approveRequest(r.getId(),f.hospital(),f.admin(),"PRIVATE_REVIEW_REASON");throw new IllegalStateException("Synthetic rollback");
        }));
        assertEquals(1,outbox.inbox(f.user()).size());assertEquals(5,stock.findByHospitalAndBloodType(f.hospital(),BloodType.O_POSITIVE).orElseThrow().getUnitsAvailable());
        requests.approveRequest(r.getId(),f.hospital(),f.admin(),"PRIVATE_REVIEW_REASON");
        assertEquals(2,outbox.inbox(f.user()).size());verifyNoInteractions(mail);
        long id=last(f.user());worker.deliver(id);assertEquals("SENT",state(id));
        var capture=org.mockito.ArgumentCaptor.forClass(MimeMessage.class);verify(mail).send(capture.capture());
        var bytes=new java.io.ByteArrayOutputStream();assertDoesNotThrow(()->capture.getValue().writeTo(bytes));
        String payload=bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(payload.contains("PRIVATE_MEDICAL_REASON"));assertFalse(payload.contains("PRIVATE_REVIEW_REASON"));
        var dto=new DonationDTO();dto.setHospitalId(f.hospital().getId());dto.setPreferredDate(LocalDate.now().plusDays(1));dto.setPreferredTime(LocalTime.NOON);dto.setHealthChecklistPassed(true);
        var d=donations.createDonation(dto,f.user());donations.approveDonation(d.getId(),f.hospital(),f.admin(),"PRIVATE_DONATION_REASON");
        assertEquals(4,outbox.inbox(f.user()).size());assertEquals(NotificationOutboxService.Kind.DONATION,outbox.inbox(f.user()).get(0).kind());
    }
    @Test void preparationFailureSmtpUncertaintyAuditedRetryAndInterruptedRecovery() {
        var f=fixture();var admin=superAdmin();enqueue(f.user(),"failure:"+UUID.randomUUID(),NotificationOutboxService.Kind.SUPPORT,7,"RESPONSE_AVAILABLE");long id=last(f.user());
        reset(mail);when(mail.createMimeMessage()).thenThrow(new IllegalStateException("SENSITIVE_PROVIDER_DIAGNOSTIC"));
        worker.deliver(id);assertEquals("FAILED",state(id));
        assertEquals("PREPARATION_FAILED",jdbc.queryForObject("SELECT failure_code FROM notifications WHERE id=?",String.class,id));
        outbox.retry(id,admin,"Synthetic operator retry");successfulMail();doThrow(new org.springframework.mail.MailSendException("PRIVATE_SMTP_DATA")).when(mail).send(any(MimeMessage.class));
        worker.deliver(id);assertEquals("UNKNOWN",state(id));
        outbox.retry(id,admin,"Synthetic uncertain retry acknowledged");successfulMail();worker.deliver(id);assertEquals("SENT",state(id));
        assertEquals(3,jdbc.queryForObject("SELECT attempts FROM notifications WHERE id=?",Integer.class,id));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM notification_delivery_audit WHERE notification_id=?",Integer.class,id));
        assertThrows(IllegalArgumentException.class,()->outbox.retry(id,admin,"Cannot retry sent"));
        enqueue(f.user(),"interrupted:"+UUID.randomUUID(),NotificationOutboxService.Kind.SUPPORT,8,"RESPONSE_AVAILABLE");long interrupted=last(f.user());
        assertNotNull(delivery.claim(interrupted));jdbc.update("UPDATE notifications SET claimed_at=? WHERE id=?",LocalDateTime.now().minusMinutes(11),interrupted);
        delivery.recoverInterrupted();assertEquals("UNKNOWN",state(interrupted));
        assertNull(delivery.claim(interrupted));
    }
    @Test void consentIsSeparateDefaultsClosedAndRecheckedWithLanguageChanges() {
        var f=fixture();var prefs=outbox.preferences(f.user());assertFalse(prefs.urgent());assertFalse(prefs.reminder());
        enqueue(f.user(),"urgent:1:1",NotificationOutboxService.Kind.URGENT,1,"PUBLISHED");
        enqueue(f.user(),"reminder:no",NotificationOutboxService.Kind.REMINDER,1,"REMINDER");assertTrue(outbox.inbox(f.user()).isEmpty());
        outbox.updatePreferences(f.user(),true,false,"my");
        String key="urgent:1:1";enqueue(f.user(),key,NotificationOutboxService.Kind.URGENT,1,"PUBLISHED");enqueue(f.user(),key,NotificationOutboxService.Kind.URGENT,1,"PUBLISHED");
        assertEquals(1,outbox.inbox(f.user()).size());long urgent=last(f.user());
        enqueue(f.user(),"reminder:no2",NotificationOutboxService.Kind.REMINDER,1,"REMINDER");assertEquals(1,outbox.inbox(f.user()).size());
        outbox.updatePreferences(f.user(),false,true,"en");assertEquals("SUPPRESSED",state(urgent));
        enqueue(f.user(),"reminder:yes",NotificationOutboxService.Kind.REMINDER,1,"REMINDER");long reminder=last(f.user());
        outbox.updatePreferences(f.user(),false,true,"my");var claim=delivery.claim(reminder);assertNotNull(claim);assertEquals("my",claim.item().language());
        var email=renderer.render(claim.item());assertTrue(email.text().contains("ဆက်တင်"));assertTrue(email.html().contains("#b42332"));
        assertTrue(email.text().contains("/user/notification-settings"));assertTrue(email.html().contains("max-width:600px"));
        outbox.updatePreferences(f.user(),false,false,"my");enqueue(f.user(),"transactional:"+UUID.randomUUID(),NotificationOutboxService.Kind.SUPPORT,9,"RESPONSE_AVAILABLE");
        assertEquals("PENDING",state(last(f.user())));
    }
    @Test void concurrentClaimsAndEventDeduplicationSendOnce() throws Exception {
        var f=fixture();String key="dedup:"+UUID.randomUUID();
        race(()->{enqueue(f.user(),key,NotificationOutboxService.Kind.SUPPORT,1,"RESPONSE_AVAILABLE");return true;},
             ()->{enqueue(f.user(),key,NotificationOutboxService.Kind.SUPPORT,1,"RESPONSE_AVAILABLE");return true;});
        assertEquals(1,outbox.inbox(f.user()).size());long id=last(f.user());successfulMail();
        race(()->{worker.deliver(id);return true;},()->{worker.deliver(id);return true;});
        assertEquals("SENT",state(id));assertEquals(1,jdbc.queryForObject("SELECT attempts FROM notifications WHERE id=?",Integer.class,id));verify(mail,times(1)).send(any(MimeMessage.class));
    }
    @Test void inboxOwnershipAdminPrivacyCsrfAndRealTemplates() throws Exception {
        var f=fixture();var other=fixture();var admin=superAdmin();enqueue(f.user(),"private:"+UUID.randomUUID(),NotificationOutboxService.Kind.SUPPORT,7,"RESPONSE_AVAILABLE");long id=last(f.user());
        assertTrue(outbox.inbox(other.user()).isEmpty());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->outbox.markRead(id,other.user()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->outbox.problems(f.user()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->outbox.retry(id,f.admin(),"No permission"));
        mvc.perform(get("/user/notifications").session(session(f.user())).with(user(f.user().getEmail()).roles("USER"))).andExpect(status().isOk());
        mvc.perform(get("/user/notification-settings").session(session(f.user())).with(user(f.user().getEmail()).roles("USER"))).andExpect(status().isOk());
        mvc.perform(post("/user/notification-settings").session(session(f.user())).with(user(f.user().getEmail()).roles("USER")).param("language","my")).andExpect(status().isForbidden());
        mvc.perform(post("/user/notification-settings").session(session(f.user())).with(user(f.user().getEmail()).roles("USER")).with(csrf()).param("language","my").param("urgent","true")).andExpect(redirectedUrl("/user/notification-settings"));
        mvc.perform(post("/user/notifications/"+id+"/read").session(session(f.user())).with(user(f.user().getEmail()).roles("USER")).with(csrf())).andExpect(redirectedUrl("/user/notifications"));
        assertNotNull(outbox.inbox(f.user()).get(0).readAt());
        jdbc.update("UPDATE notifications SET delivery_state='FAILED',failure_code='PREPARATION_FAILED' WHERE id=?",id);
        mvc.perform(get("/admin/notification-deliveries").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(f.user().getEmail()))));
        mvc.perform(post("/admin/notification-deliveries/"+id+"/retry").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")).param("reason","Synthetic retry")).andExpect(status().isForbidden());
        mvc.perform(post("/admin/notification-deliveries/"+id+"/retry").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")).with(csrf()).param("reason","Synthetic retry")).andExpect(redirectedUrl("/admin/notification-deliveries"));
        assertEquals("PENDING",state(id));
        mvc.perform(get("/user/notifications")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/user/notifications").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isForbidden());
    }
    @Test void rollbackAndInvalidPayloadLeaveNoQueueAndBannedAccountSuppressed() {
        var f=fixture();
        assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
            outbox.enqueue(f.user().getId(),"rollback",NotificationOutboxService.Kind.SUPPORT,1,"RESPONSE_AVAILABLE",null);throw new IllegalStateException("Rollback");
        }));assertTrue(outbox.inbox(f.user()).isEmpty());
        assertThrows(IllegalArgumentException.class,()->enqueue(f.user(),"invalid",NotificationOutboxService.Kind.REQUEST,1,"PRIVATE_CLINICAL_TEXT"));
        assertTrue(outbox.inbox(f.user()).isEmpty());
        enqueue(f.user(),"banned",NotificationOutboxService.Kind.SUPPORT,1,"RESPONSE_AVAILABLE");long id=last(f.user());
        jdbc.update("UPDATE users SET status='BANNED' WHERE id=?",f.user().getId());assertNull(delivery.claim(id));assertEquals("SUPPRESSED",state(id));
    }
    @Test void criticalRequestDoesNotBypassHospitalReviewedUrgentPublication() {
        var f=fixture();outbox.updatePreferences(f.user(),true,false,"en");
        jdbc.update("UPDATE blood_inventory SET units_available=0 WHERE hospital_id=?",f.hospital().getId());
        var dto=new BloodRequestDTO();dto.setHospitalId(f.hospital().getId());dto.setQuantity(1);dto.setBloodType("O_POSITIVE");
        dto.setUrgency("CRITICAL");dto.setRegion("Synthetic Region");dto.setNeededDate(LocalDate.now().plusDays(1));
        dto.setContactPhone("5550100");dto.setMedicalReason("PRIVATE_MEDICAL_REASON");
        var request=requests.createBloodRequest(dto,f.user());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE recipient_id=? AND kind='URGENT' AND source_id=?",
                Integer.class,f.user().getId(),request.getId()));
    }
    @Test
    @EnabledIfEnvironmentVariable(named="REDHOPE_T09_SANDBOX",matches="true")
    void sandboxAuthenticationOnlyDoesNotSendMessages() {
        var smtp=new org.springframework.mail.javamail.JavaMailSenderImpl();smtp.setHost("sandbox.smtp.mailtrap.io");smtp.setPort(2525);
        smtp.setUsername(System.getenv("SPRING_MAIL_USERNAME"));smtp.setPassword(System.getenv("SPRING_MAIL_PASSWORD"));
        var props=smtp.getJavaMailProperties();props.setProperty("mail.smtp.auth","true");props.setProperty("mail.smtp.starttls.enable","true");
        props.setProperty("mail.smtp.starttls.required","true");props.setProperty("mail.smtp.connectiontimeout","5000");props.setProperty("mail.smtp.timeout","5000");
        try { smtp.testConnection();System.out.println("T09 Sandbox TLS/authentication passed; no message sent."); }
        catch (Exception ex) {
            safeTypes(ex,0);fail("Sandbox connection/authentication failed; safe category="+MailFailureCode.classify(ex));
        }
    }
    static void safeTypes(Throwable error,int depth) {
        if (error==null || depth>8) return;
        System.out.println("T09 safe SMTP exception type: "+error.getClass().getSimpleName()+"; category="+MailFailureCode.classify(error));
        safeTypes(error.getCause(),depth+1);
        if (error instanceof jakarta.mail.MessagingException messaging && messaging.getNextException()!=error.getCause()) safeTypes(messaging.getNextException(),depth+1);
        if (error instanceof org.springframework.mail.MailSendException sent) for (Exception nested:sent.getFailedMessages().values()) safeTypes(nested,depth+1);
    }
    @Test
    @EnabledIfEnvironmentVariable(named="REDHOPE_T09_SANDBOX",matches="true")
    void applicationGeneratedEnglishAndBurmeseSandboxSmtp() throws Exception {
        String username=System.getenv("SPRING_MAIL_USERNAME"), password=System.getenv("SPRING_MAIL_PASSWORD");
        assertNotNull(username);assertNotNull(password);assertFalse(username.contains("placeholder"));
        var sandbox=new org.springframework.mail.javamail.JavaMailSenderImpl();
        sandbox.setHost("sandbox.smtp.mailtrap.io");sandbox.setPort(2525);sandbox.setUsername(username);sandbox.setPassword(password);
        var props=sandbox.getJavaMailProperties();props.setProperty("mail.smtp.auth","true");
        props.setProperty("mail.smtp.starttls.enable","true");props.setProperty("mail.smtp.starttls.required","true");
        props.setProperty("mail.smtp.connectiontimeout","5000");props.setProperty("mail.smtp.timeout","5000");props.setProperty("mail.smtp.writetimeout","5000");
        var observed=spy(sandbox);
        doAnswer(inv->{try{return inv.callRealMethod();}catch(Exception ex){safeTypes(ex,0);throw ex;}}).when(observed).send(any(MimeMessage.class));
        var sandboxWorker=new NotificationWorker(jdbc,delivery,renderer,observed,"synthetic@example.test","Redhope",false);
        for (String language:List.of("en","my")) {
            if (language.equals("my")) Thread.sleep(11000); // Sandbox plan limits; never auto-retry uncertain mail.
            var f=fixture();outbox.updatePreferences(f.user(),false,false,language);var request=request(f);
            requests.approveRequest(request.getId(),f.hospital(),f.admin(),"PRIVATE_SYNTHETIC_REVIEW_REASON");
            long id=last(f.user());sandboxWorker.deliver(id);
            String failure=jdbc.queryForObject("SELECT failure_code FROM notifications WHERE id=?",String.class,id);
            assertEquals("SENT",state(id),"Synthetic Sandbox notification #"+id+" did not complete; safe category="+failure);
            System.out.println("T09 synthetic Sandbox SMTP accepted: notification ID "+id+", language "+language+"; independently inspect inbox, content and X-RedHope-Notification-ID.");
        }
        var sandboxAccountWorker=new AccountMailWorker(accountQueue,jdbc,observed,new EmailTemplateService(thymeleafEngine()),"synthetic@example.test","Redhope","http://127.0.0.1:18081",false);
        for (var purpose:AccountActionTokenService.Purpose.values()) {
            Thread.sleep(11000);
            User owner;
            if (purpose==AccountActionTokenService.Purpose.EMAIL_RECOVERY) {
                owner=superAdmin();outbox.updatePreferences(owner,false,false,"my");
                operator.startRecovery(owner.getId(),owner.getEmail(),owner.getPhone(),"t09-sandbox-recovery-"+UUID.randomUUID()+"@example.test","synthetic.operator","PHONE");
            } else {
                var f=fixture();owner=f.admin();outbox.updatePreferences(owner,false,false,purpose==AccountActionTokenService.Purpose.PASSWORD_SETUP?"en":"my");
                passwordMail(owner,purpose);
            }
            long id=accountId(owner);sandboxAccountWorker.deliver(id);
            assertEquals("SENT",accountState(id),"Synthetic account mail #"+id+" failed; safe category="+jdbc.queryForObject("SELECT failure_code FROM account_mail_outbox WHERE id=?",String.class,id));
            System.out.println("T09 synthetic Sandbox account SMTP accepted: account mail ID "+id+", purpose "+purpose+"; independently inspect inbox; do not copy token links.");
        }
    }
    long accountId(User user) { return jdbc.queryForObject("SELECT MAX(id) FROM account_mail_outbox WHERE user_id=?",Long.class,user.getId()); }
    String accountState(long id) { return jdbc.queryForObject("SELECT delivery_state FROM account_mail_outbox WHERE id=?",String.class,id); }
    void passwordMail(User user,AccountActionTokenService.Purpose purpose) {
        new TransactionTemplate(transactions).executeWithoutResult(tx->accountMail.sendPasswordLink(user.getId(),user.getEmail(),purpose));
    }
    @Test void accountMailIsAtomicEncryptedRestartableAndNeverExtendsTokenExpiry() {
        var f=fixture();successfulMail();
        assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
            accountMail.sendPasswordLink(f.admin().getId(),f.admin().getEmail(),AccountActionTokenService.Purpose.PASSWORD_SETUP);
            throw new IllegalStateException("rollback");
        }));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM account_mail_outbox WHERE user_id=?",Integer.class,f.admin().getId()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM account_action_tokens WHERE user_id=?",Integer.class,f.admin().getId()));
        passwordMail(f.admin(),AccountActionTokenService.Purpose.PASSWORD_SETUP);long id=accountId(f.admin());verifyNoInteractions(mail);
        String sealed=jdbc.queryForObject("SELECT sealed_payload FROM account_mail_outbox WHERE id=?",String.class,id);
        assertFalse(sealed.contains(f.admin().getEmail()));assertFalse(sealed.contains("token="));
        // A fresh worker has no in-memory source event or token; durable state is sufficient.
        var restarted=new AccountMailWorker(accountQueue,jdbc,mail,new EmailTemplateService(thymeleafEngine()),"synthetic@example.test","Redhope","http://127.0.0.1:18081",false);
        restarted.deliver(id);assertEquals("SENT",accountState(id));
        assertNull(jdbc.queryForObject("SELECT sealed_payload FROM account_mail_outbox WHERE id=?",String.class,id));
        var capture=org.mockito.ArgumentCaptor.forClass(MimeMessage.class);verify(mail).send(capture.capture());
        String body=mimeText(capture.getValue());assertTrue(body.contains("/account/password#id="+f.admin().getId()+"&purpose=setup&token="));
        var match=java.util.regex.Pattern.compile("token=([A-Za-z0-9_-]{43})").matcher(body);assertTrue(match.find());String token=match.group(1);
        assertTrue(passwords.change(f.admin().getId(),token,"synthetic-password-1",AccountActionTokenService.Purpose.PASSWORD_SETUP));
        assertFalse(passwords.change(f.admin().getId(),token,"synthetic-password-2",AccountActionTokenService.Purpose.PASSWORD_SETUP));
        assertThrows(IllegalArgumentException.class,()->accountQueue.retry(id,superAdmin(),"Cannot resend sent"));
    }
    @Test void accountFailuresRetryAuditExpiryAndDestinationProtection() {
        var f=fixture();var admin=superAdmin();passwordMail(f.user(),AccountActionTokenService.Purpose.PASSWORD_RESET);long id=accountId(f.user());
        var expiry=jdbc.queryForObject("SELECT t.expires_at FROM account_action_tokens t JOIN account_mail_outbox m ON m.token_hash=t.token_hash WHERE m.id=?",java.sql.Timestamp.class,id);
        reset(mail);when(mail.createMimeMessage()).thenThrow(new IllegalStateException("PRIVATE_TEMPLATE_DETAILS"));
        accountWorker.deliver(id);assertEquals("FAILED",accountState(id));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->accountQueue.retry(id,f.admin(),"denied"));
        accountQueue.retry(id,admin,"Synthetic preparation retry");successfulMail();
        doThrow(new org.springframework.mail.MailAuthenticationException("PRIVATE_SMTP_DETAILS")).when(mail).send(any(MimeMessage.class));
        accountWorker.deliver(id);assertEquals("UNKNOWN",accountState(id));
        assertEquals("SMTP_AUTHENTICATION",jdbc.queryForObject("SELECT failure_code FROM account_mail_outbox WHERE id=?",String.class,id));
        assertNull(accountQueue.claim(id));accountQueue.retry(id,admin,"Synthetic uncertain retry acknowledged");
        successfulMail();accountWorker.deliver(id);assertEquals("SENT",accountState(id));
        assertEquals(expiry,jdbc.queryForObject("SELECT t.expires_at FROM account_action_tokens t JOIN account_mail_outbox m ON m.token_hash=t.token_hash WHERE m.id=?",java.sql.Timestamp.class,id));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM account_mail_delivery_audit WHERE delivery_id=?",Integer.class,id));
        passwordMail(f.user(),AccountActionTokenService.Purpose.PASSWORD_RESET);long expired=accountId(f.user());
        jdbc.update("UPDATE account_action_tokens t JOIN account_mail_outbox m ON m.token_hash=t.token_hash SET t.expires_at=? WHERE m.id=?",LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1),expired);
        successfulMail();accountWorker.deliver(expired);assertEquals("SUPPRESSED",accountState(expired));verifyNoInteractions(mail);
        assertNull(jdbc.queryForObject("SELECT sealed_payload FROM account_mail_outbox WHERE id=?",String.class,expired));
        passwordMail(f.user(),AccountActionTokenService.Purpose.PASSWORD_RESET);long changed=accountId(f.user());
        jdbc.update("UPDATE users SET email=? WHERE id=?","changed-"+UUID.randomUUID()+"@example.test",f.user().getId());
        accountWorker.deliver(changed);assertEquals("FAILED",accountState(changed));verifyNoInteractions(mail);
    }
    @Test void recoveryMailUsesOnlyVerifiedReplacementAndOriginalFiveMinuteToken() {
        var admin=superAdmin();String replacement="t09-recovery-"+UUID.randomUUID()+"@example.test";
        operator.startRecovery(admin.getId(),admin.getEmail(),admin.getPhone(),replacement,"synthetic.operator","PHONE");long id=accountId(admin);
        var claim=accountQueue.claim(id);assertNotNull(claim);var payload=accountQueue.payload(claim);
        assertEquals(replacement,payload.address());assertEquals("EMAIL_RECOVERY",claim.purpose());
        long seconds=java.time.Duration.between(LocalDateTime.now(ZoneOffset.UTC),claim.expiresAt()).getSeconds();assertTrue(seconds>240 && seconds<=300);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM super_admin_recovery WHERE token_hash=? AND replacement_email=?",Integer.class,claim.tokenHash(),replacement));
        assertFalse(claim.toString().contains(payload.token()));assertFalse(payload.toString().contains(replacement));
        new TransactionTemplate(transactions).executeWithoutResult(tx->tokens.invalidateRecoveryTokens(admin.getId()));
        assertThrows(IllegalStateException.class,()->accountQueue.payload(claim));
        accountQueue.failed(claim,false,"PREPARATION_FAILED");assertThrows(IllegalArgumentException.class,()->accountQueue.retry(id,admin,"Expired action"));
        accountQueue.recoverInterrupted();assertNull(jdbc.queryForObject("SELECT sealed_payload FROM account_mail_outbox WHERE id=?",String.class,id));
    }
    @Test void hospitalLanguageSupportHookAndAccountDeliveryMvcArePrivateAndCsrfProtected() throws Exception {
        var f=fixture();var admin=superAdmin();outbox.updatePreferences(f.admin(),true,true,"my");
        assertFalse(outbox.preferences(f.admin()).urgent());assertFalse(outbox.preferences(f.admin()).reminder());
        new TransactionTemplate(transactions).executeWithoutResult(tx->outbox.supportResponse(12345,f.admin().getId()));
        var notification=outbox.inbox(f.admin()).get(0);assertEquals("/hospital/support/responses/12345",notification.path());
        assertEquals("my",notification.language());assertTrue(renderer.render(notification).text().contains("/hospital/support/responses/12345"));
        assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{outbox.supportResponse(12346,f.admin().getId());throw new IllegalStateException("rollback");}));
        assertEquals(1,outbox.inbox(f.admin()).size());
        mvc.perform(get("/hospital/notification-settings").session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isOk());
        mvc.perform(post("/hospital/notification-settings").session(session(f.admin())).with(user(f.admin().getEmail()).roles("HOSPITAL_ADMIN")).param("language","en")).andExpect(status().isForbidden());
        passwordMail(f.admin(),AccountActionTokenService.Purpose.PASSWORD_RESET);long id=accountId(f.admin());
        jdbc.update("UPDATE account_mail_outbox SET delivery_state='FAILED' WHERE id=?",id);
        mvc.perform(get("/admin/notification-deliveries").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(f.admin().getEmail()))));
        mvc.perform(post("/admin/account-mail/"+id+"/retry").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")).param("reason","Synthetic retry")).andExpect(status().isForbidden());
        mvc.perform(post("/admin/account-mail/"+id+"/retry").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")).with(csrf()).param("reason","Synthetic retry")).andExpect(redirectedUrl("/admin/notification-deliveries"));
        assertEquals("PENDING",accountState(id));
    }
    @Test void dashboardKeepsActionTimeAndNextStepWhenEmailFails() throws Exception {
        var f=fixture();var request=request(f);requests.approveRequest(request.getId(),f.hospital(),f.admin(),"PRIVATE_REVIEW_REASON");
        long id=last(f.user());jdbc.update("UPDATE notifications SET delivery_state='FAILED',failure_code='PREPARATION_FAILED' WHERE id=?",id);
        mvc.perform(get("/user/dashboard").session(session(f.user())).with(user(f.user().getEmail()).roles("USER")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Latest updates")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/user/requests/"+request.getId())))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("FAILED")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("PRIVATE_REVIEW_REASON"))));
        assertEquals("APPROVED",jdbc.queryForObject("SELECT status FROM blood_requests WHERE id=?",String.class,request.getId()));
    }
    @Test void accountConcurrentWorkersAndInterruptedRecoveryNeverAutoResend() throws Exception {
        var f=fixture();passwordMail(f.user(),AccountActionTokenService.Purpose.PASSWORD_RESET);long id=accountId(f.user());successfulMail();
        race(()->{accountWorker.deliver(id);return true;},()->{accountWorker.deliver(id);return true;});
        assertEquals("SENT",accountState(id));verify(mail,times(1)).send(any(MimeMessage.class));
        passwordMail(f.user(),AccountActionTokenService.Purpose.PASSWORD_RESET);long interrupted=accountId(f.user());assertNotNull(accountQueue.claim(interrupted));
        jdbc.update("UPDATE account_mail_outbox SET claimed_at=? WHERE id=?",LocalDateTime.now().minusMinutes(11),interrupted);
        accountQueue.recoverInterrupted();assertEquals("UNKNOWN",accountState(interrupted));assertNull(accountQueue.claim(interrupted));
    }
    static org.thymeleaf.TemplateEngine thymeleafEngine() {
        var resolver=new org.thymeleaf.templateresolver.ClassLoaderTemplateResolver();resolver.setPrefix("templates/");resolver.setSuffix(".html");resolver.setCharacterEncoding("UTF-8");
        var engine=new org.thymeleaf.TemplateEngine();engine.setTemplateResolver(resolver);return engine;
    }
    static String mimeText(MimeMessage message) {
        try {
            message.saveChanges();
            return plainText(message);
        } catch (Exception ex) { throw new IllegalStateException("Cannot inspect synthetic MIME."); }
    }
    static String plainText(jakarta.mail.Part part) throws Exception {
        if (part.isMimeType("text/plain")) return part.getContent().toString();
        if (part.getContent() instanceof jakarta.mail.Multipart multipart) {
            for (int i=0;i<multipart.getCount();i++) { String result=plainText(multipart.getBodyPart(i));if (!result.isEmpty()) return result; }
        }
        return "";
    }
    int race(Callable<Boolean> a,Callable<Boolean> b) throws Exception {
        var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var start=new CountDownLatch(1);
        try {var first=pool.submit(()->{ready.countDown();assertTrue(start.await(10,TimeUnit.SECONDS));return a.call();});
            var second=pool.submit(()->{ready.countDown();assertTrue(start.await(10,TimeUnit.SECONDS));return b.call();});
            assertTrue(ready.await(10,TimeUnit.SECONDS));start.countDown();return (first.get(30,TimeUnit.SECONDS)?1:0)+(second.get(30,TimeUnit.SECONDS)?1:0);
        } finally {start.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(30,TimeUnit.SECONDS));}
    }
}
