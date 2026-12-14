package com.redhope.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.redhope.RedHopeApplication;
import com.redhope.dto.request.*;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;

/** Explicit isolated verification on retained synthetic V2 MySQL data; no default connections or live mail. */
@EnabledIfEnvironmentVariable(named="REDHOPE_T11_VERIFY",matches="true")
@SpringBootTest(classes=RedHopeApplication.class,properties={"redhope.notifications.worker-enabled=false","redhope.notifications.workflow-worker-enabled=false"})
@AutoConfigureMockMvc @ActiveProfiles("v2")
@org.springframework.transaction.annotation.Transactional
class T11AdminAcceptanceTest {
    static final String URL="jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry r){
        if(!URL.equals(System.getenv("V2_DATABASE_URL"))||!"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST"))||!"2525".equals(System.getenv("SPRING_MAIL_PORT")))throw new IllegalStateException("Authorized V2/Sandbox configuration required.");
        r.add("spring.datasource.url",()->URL);r.add("spring.datasource.username",()->System.getenv("V2_DATABASE_USER"));r.add("spring.datasource.password",()->System.getenv("V2_DATABASE_PASSWORD"));r.add("spring.flyway.target",()->"19");r.add("spring.flyway.enabled",()->true);r.add("spring.sql.init.mode",()->"never");r.add("spring.jpa.hibernate.ddl-auto",()->"validate");
    }

    @Autowired HospitalService service;
    @Autowired InventoryService inventory;
    @Autowired OperationsService operations;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired JdbcTemplate db;
    @Autowired PublicDirectoryService directory;
    @MockBean AccountMailService accountMail;
    @MockBean JavaMailSender mail;

    @Test void onboardingAndPublication() throws Exception {
        assertTrue(Runtime.version().feature() >= 21);
        assertEquals("redhope_V2_test",db.queryForObject("SELECT DATABASE()",String.class));
        var admin = users.findById(db.queryForObject(
                "SELECT id FROM users WHERE role_id='ROLE_SUPER_ADMIN' AND status='ACTIVE'",Long.class)).orElseThrow();
        String key = UUID.randomUUID().toString();
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(3,3,1),"jpg",bytes);
        String photo = java.util.Base64.getEncoder().encodeToString(bytes.toByteArray());
        var h = service.registerHospital(key,"City","Street","desk@example.test","5550100",
                "Operator",key+"@example.test",null,admin,
                new HospitalService.Listing("ဆေးရုံ","မြို့","လမ်း","Region","တိုင်း","Town","မြို့နယ်",photo,true));
        hospitals.flush();
        long id = h.getId();
        assertTrue(db.queryForObject("SELECT LENGTH(photo) FROM hospital_photos WHERE hospital_id=?",Integer.class,id)>0);
        var staff = users.findByEmail(key+"@example.test").orElseThrow();
        assertEquals(id,staff.getHospitalId().longValue());
        assertEquals(1,hospitals.applicationDestinations().stream().filter(d->d.getId()==id).count());
        service.toggleHospitalStatus(id,admin,"Suspend test");
        hospitals.flush();
        assertFalse(hospitals.applicationDestinations().stream().anyMatch(d->d.getId()==id));
        service.toggleHospitalStatus(id,admin,"Resume test");
        hospitals.flush();
        assertTrue(hospitals.applicationDestinations().stream().anyMatch(d->d.getId()==id));

        var f = new PublicFacilityForm();
        f.setName("Clinic "+key);
        f.setCity("City");
        f.setRegion("Region");
        f.setTownship("Town");
        f.setAddress("Street");
        f.setPhone("5550100");
        f.setVerificationMethod("DIRECT_FACILITY");
        f.setVerificationNote("Direct confirmation for rollback check");
        long facility = directory.save(null,f,admin);
        long pending = db.queryForObject("SELECT id FROM hospitals WHERE directory_facility_id=?",Long.class,facility);
        service.connectPending(pending,"other-"+key+"@example.test","Local confirmation",admin);
        hospitals.flush();
        assertEquals(pending,directory.publicFacility(facility).partnerHospitalId().longValue());
        assertEquals(com.redhope.enums.BloodType.values().length,db.queryForObject(
                "SELECT COUNT(*) FROM blood_inventory WHERE hospital_id=?",Integer.class,pending).intValue());
        f.setArchived(true);
        directory.save(facility,f,admin);
        assertFalse(hospitals.applicationDestinations().stream().anyMatch(d->d.getId()==pending));
        assertEquals(0L,operations.hospital(staff,7,null,null).get("requestsTotal"));
        assertEquals(1,operations.network(admin,7,id,null,null,null).get("siteCount"));
        assertThrows(IllegalArgumentException.class,()->
                inventory.updateStock(hospitals.findById(pending).orElseThrow(),com.redhope.enums.BloodType.A_POSITIVE,
                        1,1,0,"Wrong hospital",staff));
    }
}
