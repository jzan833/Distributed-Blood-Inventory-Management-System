package com.redhope.service;

import com.redhope.RedHopeApplication;
import com.redhope.entity.User;
import com.redhope.enums.*;
import com.redhope.repository.UserRepository;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="REDHOPE_T15_VERIFY",matches="true|database")
@ActiveProfiles("v2")
@SpringBootTest(classes=RedHopeApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties={"server.address=127.0.0.1","spring.sql.init.mode=never","spring.jpa.hibernate.ddl-auto=validate",
        "redhope.notifications.worker-enabled=false","redhope.notifications.workflow-worker-enabled=false"})
class T15ReleaseTest {
    @DynamicPropertySource
    static void restrict(DynamicPropertyRegistry properties) {
        String url = System.getenv("V2_DATABASE_URL");
        if (url == null || !url.matches("jdbc:mariadb://127[.]0[.]0[.]1:13306/redhope_t15_clean_[0-9a-f]{12}[?]allowPublicKeyRetrieval=true")
                || !"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST"))
                || !"2525".equals(System.getenv("SPRING_MAIL_PORT"))) throw new IllegalStateException("Restricted launcher required");
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> System.getenv("V2_DATABASE_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("V2_DATABASE_PASSWORD"));
    }

    @LocalServerPort int port;
    @Autowired Flyway flyway;
    @Autowired JdbcTemplate db;
    @Autowired OperatorAccountService operator;
    @Autowired AccountActionTokenService tokens;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;
    @Autowired PasswordResetService passwords;
    @Autowired UserRepository users;
    @Autowired HospitalService hospitals;
    @Autowired InventoryService inventory;
    @Autowired TransferService transfers;

    private User setup(String email, String password) {
        var user = users.findByEmail(email).orElseThrow();
        var purpose = AccountActionTokenService.Purpose.PASSWORD_SETUP;
        var token = transaction.execute(tx -> tokens.issue(user.getId(),purpose,Duration.ofMinutes(5)));
        assertTrue(passwords.change(user.getId(),token,password,purpose));
        assertFalse(passwords.change(user.getId(),token,password,purpose));
        return users.findById(user.getId()).orElseThrow();
    }

    @Test void freshRelease() throws Exception {
        flyway.validate();
        assertEquals("19",flyway.info().current().getVersion().getVersion());
        assertEquals(18,flyway.info().applied().length);
        assertEquals(0,users.count());
        assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM public_content WHERE published AND source_url LIKE 'https://%'",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM blood_inventory",Integer.class));
        assertEquals(12,db.queryForObject("""
            SELECT COUNT(*) FROM public_facilities f JOIN hospitals h ON h.directory_facility_id=f.id
            WHERE h.status='PENDING' AND f.source_url LIKE 'https://%' AND f.phone<>'' AND f.address<>''
            AND f.partner_hospital_id IS NULL AND f.catalogue_id<0
            """,Integer.class));
        System.out.println("T15 migrations and directory passed");
        String password = UUID.randomUUID().toString();
        operator.bootstrap("Synthetic Admin","operator@example.test","5550100","Example");
        var root = setup("operator@example.test",password);
        assertThrows(IllegalStateException.class, () -> operator.bootstrap("Second","second@example.test","5550100","Example"));

        // A missing history table must stop the migration even on a populated target.
        var unmanaged = Flyway.configure().configuration(flyway.getConfiguration())
                .table("absent_history").load();
        var refusal = assertThrows(FlywayException.class, unmanaged::migrate);
        assertTrue(refusal.getMessage().contains("non-empty schema"));
        assertEquals(0,db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_name='absent_history'
                """,Integer.class));
        assertEquals(0,flyway.migrate().migrationsExecuted);
        assertEquals(root.getId(),users.findByEmail("operator@example.test").orElseThrow().getId());
        assertEquals(12,db.queryForObject("SELECT COUNT(*) FROM public_facilities",Integer.class));
        assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM public_content",Integer.class));
        System.out.println("T15 bootstrap, unmanaged schema refusal and repeat migration passed");
        if ("database".equals(System.getenv("REDHOPE_T15_VERIFY"))) return;

        long sender = 0;
        for (int i=1;i<=20;i++) {
            String email = "site"+i+"@example.test";
            var h = hospitals.createHospital("Synthetic hospital "+i,"Example","Example",email,"5550100","Synthetic",email,null,root);
            if (i<=2) {
                var admin = setup(email,password);
                if (i==1) {
                    sender = h.getId();
                    inventory.updateStock(h,BloodType.O_POSITIVE,10,1,0,"Opening count",admin);
                }
            }
        }
        assertEquals(20,users.countByRole(Role.ROLE_HOSPITAL_ADMIN));
        assertEquals(160,db.queryForObject("SELECT COUNT(*) FROM blood_inventory",Integer.class));
        for (int i=0;i<25;i++) transfers.request("site2@example.test",sender,BloodType.O_POSITIVE,1);
        System.out.println("T15 bootstrap and 20 active hospitals passed");
        var builder = new ProcessBuilder("node","scripts/t15-browser.mjs",Integer.toString(port),Long.toString(sender));
        builder.environment().keySet().removeIf(k -> k.matches("(?i)(SPRING|V2|MAIL|DB|REDHOPE|MYSQL|FLYWAY)_.*"));
        builder.environment().put("T15_FIXTURE",password);
        var child = builder.redirectErrorStream(true).start();
        try {
            assertTrue(child.waitFor(240,TimeUnit.SECONDS));
            child.inputReader().lines().filter(line -> line.startsWith("T15 ")).forEach(System.out::println);
            assertEquals(0,child.exitValue());
        } finally { if (child.isAlive()) child.destroyForcibly(); }
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM hospital_transfers WHERE state='RECEIVED'",Integer.class));
        assertEquals(10,db.queryForObject("SELECT SUM(units_available) FROM blood_inventory",Integer.class));
        assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM support_messages",Integer.class));
    }
}
