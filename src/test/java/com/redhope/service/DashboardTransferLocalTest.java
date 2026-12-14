package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.*;
import com.redhope.repository.TransferRepository;
import com.redhope.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="REDHOPE_DASHBOARD_TRANSFER_VERIFY", matches="true")
class DashboardTransferLocalTest {
    @Test void temporaryTablesOnly() throws Exception {
        String url = "jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
        assertTrue(url.equals(System.getenv("V2_DATABASE_URL")));
        assertEquals("sandbox.smtp.mailtrap.io", System.getenv("SPRING_MAIL_HOST"));
        assertEquals("2525", System.getenv("SPRING_MAIL_PORT"));
        try (var source = new SingleConnectionDataSource(url, System.getenv("V2_DATABASE_USER"),
                System.getenv("V2_DATABASE_PASSWORD"), true)) {
            var db = new JdbcTemplate(source);
            assertEquals("redhope_V2_test", db.queryForObject("SELECT DATABASE()", String.class));
            db.execute("CREATE TEMPORARY TABLE users(id BIGINT PRIMARY KEY,role_id VARCHAR(50),status VARCHAR(20),last_donation_date DATE)");
            db.execute("""
                    CREATE TEMPORARY TABLE public_facilities AS
                    SELECT id,name,name_my,city,region,township,address,verification_note,directory_state
                    FROM public_facilities WHERE 1=0
                    """);
            for (String table : List.of("notification_preferences","notifications")) {
                db.execute("CREATE TEMPORARY TABLE copy_"+table+" LIKE "+table);
                db.execute("CREATE TEMPORARY TABLE "+table+" LIKE copy_"+table);
            }
            // MySQL temporary tables cannot have foreign keys.
            for (String migration : List.of("V16__hospital_transfers","V18__saved_facilities")) {
                String ddl = new ClassPathResource("db/migration/"+migration+".sql")
                        .getContentAsString(StandardCharsets.UTF_8)
                        .replace("CREATE TABLE","CREATE TEMPORARY TABLE")
                        .replaceAll(",\\s*FOREIGN KEY [^\\n,]+","");
                for (String sql : ddl.split(";")) {
                    if (sql.isBlank()) continue;
                    assertTrue(sql.strip().startsWith("CREATE TEMPORARY TABLE "));
                    db.execute(sql);
                }
            }
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            tx.executeWithoutResult(s -> dashboard(db));
            transfers(new TransferRepository(db), tx);
            reports(db);
        }
    }

    private User donor(JdbcTemplate db, UserRepository users, long id) {
        User u = new User();
        u.setId(id);
        u.setRole(Role.ROLE_USER);
        u.setStatus(UserStatus.ACTIVE);
        when(users.findLockedById(id)).thenReturn(Optional.of(u));
        db.update("INSERT INTO users VALUES (?,'ROLE_USER','ACTIVE','2020-01-01')",id);
        return u;
    }

    private void dashboard(JdbcTemplate db) {
        var users = mock(UserRepository.class);
        var owner = donor(db,users,1);
        var other = donor(db,users,2);
        var locations = new LocationService(users,null,db);
        db.update("""
                INSERT INTO public_facilities VALUES
                (1,'Example North','North','City','Region','Town','Road','Example','PUBLISHED'),
                (2,'Example South','South','City','Region','Town','Road','Example','DRAFT')
                """);
        locations.saveFacility(owner,1,true);
        locations.saveFacility(owner,1,true);
        locations.saveFacility(owner,2,true);
        locations.saveFacility(other,1,false);
        assertEquals(List.of(1L),locations.saved(owner).stream().map(LocationService.SavedFacility::id).toList());
        assertTrue(locations.saved(other).isEmpty());
        locations.saveFacility(owner,1,false);
        assertTrue(locations.saved(owner).isEmpty());

        var queue = new NotificationOutboxService(db);
        var reminders = new DonationReminderService(db,queue,true);
        queue.updatePreferences(owner,false,true,"en");
        queue.updatePreferences(other,true,false,"my");
        reminders.poll();
        reminders.poll();
        assertEquals(1,queue.inbox(owner).size());
        assertTrue(queue.inbox(other).isEmpty());
        queue.updatePreferences(owner,false,false,"en");
        queue.updatePreferences(owner,false,true,"en");
        reminders.poll();
        assertEquals("SUPPRESSED",db.queryForObject("SELECT delivery_state FROM notifications",String.class));
    }

    private void transfers(TransferRepository repo, TransactionTemplate tx) {
        long id = repo.create(10,20,BloodType.A_POSITIVE,3);
        repo.record(id,0,2,20,"REQUEST",null,3,null,0);
        assertThrows(IllegalArgumentException.class, () -> repo.lock(id,30));
        assertTrue(repo.history(30).isEmpty());
        var initial = repo.lock(id,10);
        tx.executeWithoutResult(s -> {
            repo.transition(initial,"APPROVED",null,null);
            repo.record(id,1,1,10,"APPROVE",null,null,null,-3);
            s.setRollbackOnly();
        });
        assertEquals(List.of(initial),repo.list(20));
        assertEquals(1,repo.history(10).size());
        tx.executeWithoutResult(s -> {
            repo.transition(initial,"APPROVED",null,null);
            repo.record(id,1,1,10,"APPROVE",null,null,null,-3);
        });
        assertThrows(IllegalArgumentException.class, () -> repo.transition(initial,"APPROVED",null,null));
        assertEquals(1,repo.lock(id,20).revision());
        assertEquals(-3,((Number)repo.history(20).get(1).get("stock_delta")).intValue());
    }

    private void reports(JdbcTemplate db) {
        db.execute("CREATE TEMPORARY TABLE blood_requests(id BIGINT PRIMARY KEY, hospital_id BIGINT, requested_at DATETIME(6), status VARCHAR(30))");
        db.execute("CREATE TEMPORARY TABLE blood_donations LIKE blood_requests");
        var sites = mock(com.redhope.repository.HospitalRepository.class);
        var a = mock(com.redhope.entity.Hospital.class);
        var b = mock(com.redhope.entity.Hospital.class);
        when(a.getName()).thenReturn("Sender");
        when(b.getName()).thenReturn("Receiver");
        when(a.getId()).thenReturn(10L);
        when(b.getId()).thenReturn(20L);
        when(a.getRegion()).thenReturn("East");
        when(b.getRegion()).thenReturn("West");
        when(sites.operationalHospitals()).thenReturn(List.of(a,b));
        var service = new OperationsService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db),sites,null);
        var actor = new User();
        actor.setRole(Role.ROLE_SUPER_ADMIN);
        actor.setStatus(UserStatus.ACTIVE);
        var date = java.time.LocalDate.of(2026,12,14);
        for (int i=1;i<=26;i++)
            db.update("INSERT INTO blood_requests VALUES (?,10,'2026-12-14 23:59:59.999999','PENDING')",i);
        db.update("INSERT INTO blood_requests VALUES (27,10,'2026-12-15 00:00:00','PENDING')");
        db.update("INSERT INTO blood_donations VALUES (1,20,'2026-12-14 00:00:00','PENDING')");
        var second = service.reports(actor, OperationsService.ReportKind.REQUESTS,10L,"East",date,date,1);
        assertEquals(26L,second.get("total"));
        assertEquals(1,((List<?>)second.get("rows")).size());
        assertEquals(false,second.get("more"));
        assertEquals(1L,service.reports(actor,OperationsService.ReportKind.DONATIONS,null,"West",date,date,0).get("total"));
        var kind = OperationsService.ReportKind.TRANSFERS;
        assertEquals(1L,service.reports(actor,kind,null,null,null,null,0).get("total"));
        assertEquals(1L,service.reports(actor,kind,20L,"West",null,null,0).get("total"));
        assertEquals(0L,service.reports(actor,kind,10L,"West",null,null,0).get("total"));
    }
}
