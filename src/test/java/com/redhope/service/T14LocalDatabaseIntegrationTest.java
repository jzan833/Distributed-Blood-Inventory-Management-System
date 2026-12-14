package com.redhope.service;

import com.redhope.entity.User;
import com.redhope.enums.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="REDHOPE_T14_VERIFY",matches="true")
class T14LocalDatabaseIntegrationTest {
    private User fixture(JdbcTemplate db,long id,Role role) {
        User u = new User();
        u.setId(id);
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        u.setHospitalId(5L);
        db.update("INSERT INTO users(id,role_id,status) VALUES (?,?,'ACTIVE')",id,role.name());
        return u;
    }

    @Test void temporaryTablesOnly() throws Exception {
        String url = "jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
        assertTrue(url.equals(System.getenv("V2_DATABASE_URL")));
        assertEquals("sandbox.smtp.mailtrap.io",System.getenv("SPRING_MAIL_HOST"));
        assertEquals("2525",System.getenv("SPRING_MAIL_PORT"));
        try (var source = new SingleConnectionDataSource(url,System.getenv("V2_DATABASE_USER"),
                System.getenv("V2_DATABASE_PASSWORD"),true)) {
            JdbcTemplate db = new JdbcTemplate(source);
            assertEquals("redhope_V2_test",db.queryForObject("SELECT DATABASE()",String.class));
            db.execute("CREATE TEMPORARY TABLE users(id BIGINT PRIMARY KEY,role_id VARCHAR(50),status VARCHAR(20))");
            for (String table : List.of("notification_preferences","notifications","notification_delivery_audit")) {
                db.execute("CREATE TEMPORARY TABLE copy_"+table+" LIKE "+table);
                db.execute("CREATE TEMPORARY TABLE "+table+" LIKE copy_"+table);
            }
            // MySQL temporary tables do not support foreign keys.
            String ddl = new ClassPathResource("db/migration/V19__operations_and_support.sql")
                    .getContentAsString(StandardCharsets.UTF_8)
                    .replace("CREATE TABLE","CREATE TEMPORARY TABLE")
                    .replaceAll(",\\s*FOREIGN KEY [^\\n,]+","");
            for (String sql : ddl.split(";")) {
                if (sql.isBlank()) continue;
                assertTrue(sql.strip().startsWith("CREATE TEMPORARY TABLE "));
                db.execute(sql);
            }
            var admin = fixture(db,1,Role.ROLE_SUPER_ADMIN);
            var owner = fixture(db,2,Role.ROLE_USER);
            var hospital = fixture(db,3,Role.ROLE_HOSPITAL_ADMIN);
            var ops = new OperationsService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db),null,null);
            assertThrows(AccessDeniedException.class, () -> ops.history(hospital,null));
            assertThrows(AccessDeniedException.class, () -> ops.history(owner,null));
            verifyDashboard(db,ops,hospital);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            var queue = new NotificationOutboxService(db);
            var service = new SupportService(db,queue);
            for (User requester : List.of(owner,hospital)) {
                User other = requester == owner ? hospital : owner;
                long id = tx.execute(s -> service.open(requester,SupportService.Topic.REQUEST_DELAY));
                assertThrows(AccessDeniedException.class, () -> service.conversation(other,id));
                assertFalse(service.tickets(admin).get(0).containsKey("owner_id"));
                assertFalse(((java.util.Map<?,?>)service.conversation(admin,id).get("ticket")).containsKey("owner_id"));
                tx.executeWithoutResult(s -> {
                    service.reply(admin,id,"synthetic");
                    s.setRollbackOnly();
                });
                assertTrue(queue.inbox(requester).isEmpty());
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM support_messages WHERE ticket_id=?",Integer.class,id));
                tx.executeWithoutResult(s -> service.reply(admin,id,"synthetic"));
                var item = queue.inbox(requester).get(0);
                assertEquals("PENDING",item.deliveryState());
                assertEquals(id,service.responseTicket(requester,item.sourceId()));
                assertThrows(AccessDeniedException.class, () -> service.responseTicket(other,item.sourceId()));
                assertTrue(item.path().startsWith(requester==owner?"/user/support/":"/hospital/support/"));
                db.update("UPDATE notifications SET delivery_state='FAILED' WHERE id=?",item.id());
                tx.executeWithoutResult(s -> queue.retry(item.id(),admin,"Synthetic retry"));
                assertEquals("PENDING",queue.inbox(requester).get(0).deliveryState());
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM notification_delivery_audit WHERE notification_id=? AND actor_id=1",Integer.class,item.id()));
                tx.executeWithoutResult(s -> service.followUp(requester,id,SupportService.FollowUp.NEED_HELP));
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM support_tickets WHERE id=? AND answered=FALSE",Integer.class,id));
            }
            var history = ops.history(admin,null);
            assertEquals(List.of("NOTIFICATION_RETRY","SUPPORT_REPLY","NOTIFICATION_RETRY","SUPPORT_REPLY"),
                    history.stream().map(row -> row.get("operation")).toList());
            assertEquals(history.subList(1,4),ops.history(admin,((Number)history.get(0).get("id")).longValue()));
            assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM admin_activity WHERE actor_id=1 AND reason='REQUEST_DELAY'",Integer.class));
        }
    }

    private void verifyDashboard(JdbcTemplate db, OperationsService ops, User actor) {
        for (String table : List.of("blood_donations","blood_inventory","urgent_needs",
                "request_events","donation_events","inventory_adjustments")) {
            db.execute("CREATE TEMPORARY TABLE copy_"+table+" LIKE "+table);
            db.execute("CREATE TEMPORARY TABLE "+table+" LIKE copy_"+table);
        }
        db.execute("CREATE TEMPORARY TABLE blood_requests(id BIGINT,hospital_id BIGINT,requested_at DATETIME,status VARCHAR(40),blood_type VARCHAR(20),quantity INT,urgency VARCHAR(20),needed_date DATE,cancellation_requested BOOLEAN)");
        var day = java.time.LocalDate.of(2025,1,1);
        db.update("INSERT INTO blood_requests(id,hospital_id,requested_at,status) VALUES "
                +"(1,5,'2025-01-01 23:59:59','APPROVED'),(2,5,'2025-01-02 00:00:00','APPROVED'),"
                +"(3,6,'2025-01-01 12:00:00','APPROVED')");
        assertEquals(1L,ops.hospital(actor,7,day,day).get("requestsTotal"));
        assertEquals(2L,ops.hospital(actor,7,day,day.plusDays(1)).get("requestsTotal"));
        assertEquals(true,ops.hospital(actor,7,day.plusDays(1),day).get("dateError"));
    }
}
