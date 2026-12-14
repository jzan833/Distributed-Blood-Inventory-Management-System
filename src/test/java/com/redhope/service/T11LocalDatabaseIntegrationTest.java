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
@SpringBootTest(classes=RedHopeApplication.class,properties="redhope.notifications.worker-enabled=false")
@AutoConfigureMockMvc @ActiveProfiles("v2")
class T11LocalDatabaseIntegrationTest {
    static final String URL="jdbc:mariadb://127.0.0.1:13306/redhope_V2_test?allowPublicKeyRetrieval=true";
    @DynamicPropertySource static void isolate(DynamicPropertyRegistry r){
        if(!URL.equals(System.getenv("V2_DATABASE_URL"))||!"sandbox.smtp.mailtrap.io".equals(System.getenv("SPRING_MAIL_HOST"))||!"2525".equals(System.getenv("SPRING_MAIL_PORT")))throw new IllegalStateException("Authorized V2/Sandbox configuration required.");
        r.add("spring.datasource.url",()->URL);r.add("spring.datasource.username",()->System.getenv("V2_DATABASE_USER"));r.add("spring.datasource.password",()->System.getenv("V2_DATABASE_PASSWORD"));r.add("spring.flyway.enabled",()->true);r.add("spring.sql.init.mode",()->"never");r.add("spring.jpa.hibernate.ddl-auto",()->"validate");
    }
    @Autowired PublicDirectoryService directory;@Autowired PublicInformationService content;@Autowired UserRepository users;@Autowired HospitalRepository hospitals;@Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;
    @MockBean JavaMailSender mail;
    User superAdmin(){return users.findAll().stream().filter(u->u.getRole()==Role.ROLE_SUPER_ADMIN&&u.getStatus()==UserStatus.ACTIVE).findFirst().orElseGet(()->{var u=new User();u.setEmail("t11-admin-"+UUID.randomUUID()+"@example.test");u.setFullName("Synthetic T11 Admin");u.setPassword("synthetic-unusable-password-hash");u.setPhone("5550100");u.setCity("Synthetic City");u.setRole(Role.ROLE_SUPER_ADMIN);return users.saveAndFlush(u);});}
    Hospital hospital(){var h=new Hospital();h.setName("T11 Partner "+UUID.randomUUID());h.setCity("Synthetic City");h.setAddress("Synthetic hospital address");h.setContactEmail("partner@example.test");h.setContactPhone("5550100");return hospitals.saveAndFlush(h);}
    PublicFacilityForm facility(String name,String region,String township,BigDecimal lat,BigDecimal lon){var f=new PublicFacilityForm();f.setName(name);f.setCity("Synthetic city");f.setRegion(region);f.setTownship(township);f.setAddress("Synthetic address for "+name);f.setPhone("5550100");f.setLatitude(lat);f.setLongitude(lon);f.setVerificationMethod("OFFICIAL_SOURCE");f.setSourceName("Synthetic official facility source");f.setSourceUrl("https://www.who.int/");f.setVerificationNote("Synthetic test record checked against the cited source.");return f;}
    PublicContentForm announcement(String slug){var f=new PublicContentForm();f.setSlug(slug);f.setContentType("ANNOUNCEMENT");f.setTitleEn("Synthetic public update");f.setTitleMy("စမ်းသပ်ကြေညာချက်");f.setSummaryEn("English summary");f.setSummaryMy("မြန်မာအကျဉ်းချုပ်");f.setBodyEn("English body");f.setBodyMy("မြန်မာစာသား");f.setPublished(true);f.setDisplayOrder(100);return f;}
    MockHttpSession session(User u){var s=new MockHttpSession();s.setAttribute("REDHOPE_CREDENTIAL_VERSION",AuthenticatedAccount.fingerprint(u.getPassword()));return s;}
    @Test void officialDirectorySearchCoordinatesMapsAndCurrentData()throws Exception{
        User admin=superAdmin();String region="T11 "+UUID.randomUUID();
        BigDecimal baseLat=BigDecimal.valueOf(16.8+Math.random()/10).setScale(6,java.math.RoundingMode.HALF_UP),baseLon=BigDecimal.valueOf(96.1+Math.random()/10).setScale(6,java.math.RoundingMode.HALF_UP);
        double searchLat=baseLat.doubleValue(),searchLon=baseLon.doubleValue();
        long near=directory.save(null,facility("Clinic "+UUID.randomUUID(),region,"Township A",baseLat,baseLon),admin);
        long far=directory.save(null,facility("Clinic "+UUID.randomUUID(),region,"Township A",baseLat.add(new BigDecimal("0.010000")),baseLon.add(new BigDecimal("0.010000"))),admin);
        long noCoordinates=directory.save(null,facility("Clinic %_ "+UUID.randomUUID(),region,"Township B",null,null),admin);
        long wrongRegion=directory.save(null,facility("Clinic "+UUID.randomUUID(),"Other "+region,"Township A",new BigDecimal("16.801000"),new BigDecimal("96.101000")),admin);
        // Synthetic records remain in admin storage, but are intentionally excluded from public discovery.
        var retained=directory.adminList(admin).stream().filter(f->f.region().equals(region)).toList();assertEquals(3,retained.size());assertTrue(retained.stream().anyMatch(f->f.id()==noCoordinates));assertTrue(retained.stream().noneMatch(f->f.id()==wrongRegion));
        assertTrue(directory.search(region,null,null,null,null).isEmpty());assertTrue(directory.search(region,null,"%_",null,null).isEmpty());assertTrue(directory.search(region,"Township A",null,null,null).isEmpty());
        var nearby=directory.search(null,null,null,searchLat,searchLon);assertTrue(nearby.stream().noneMatch(x->Set.of(near,far,noCoordinates,wrongRegion).contains(x.id())));
        var publicHospital=directory.publicFacility(-1);assertTrue(publicHospital.mapUrl().startsWith("https://www.google.com/maps/search/?api=1&query="));assertFalse(publicHospital.mapUrl().contains("private"));
        mvc.perform(get("/hospitals").param("region",region).param("township","Township A")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("tel:5550100"))));
        mvc.perform(get("/hospitals/"+near)).andExpect(status().isNotFound());
        mvc.perform(post("/api/public/hospitals/nearby").contentType("application/json").content("{\"latitude\":16.8,\"longitude\":96.1}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/public/hospitals/nearby").with(csrf()).contentType("application/json").content("{\"latitude\":"+searchLat+",\"longitude\":"+searchLon+"}")).andExpect(status().isOk()).andExpect(jsonPath("$[0].distanceKm").exists()).andExpect(jsonPath("$[0].verificationNote").doesNotExist()).andExpect(jsonPath("$[0].partnerConfirmationNote").doesNotExist()).andExpect(jsonPath("$[*].id",org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem((int)near))));
        String page=java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/templates/urgent/directory.html"));assertTrue(page.contains("getCurrentPosition"));assertTrue(page.contains("permission was declined"));assertFalse(page.contains("localStorage"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM public_facilities WHERE id IN (?,?) AND latitude IS NOT NULL AND longitude IS NOT NULL",Integer.class,near,far));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM public_facilities f JOIN blood_inventory i ON i.hospital_id=f.partner_hospital_id WHERE f.id IN (?,?)",Integer.class,near,far));
    }
    @Test void sourceVerificationPartnershipAndArchivalAreIndependent(){
        User admin=superAdmin();Hospital partner=hospital();String region="T11 partner "+UUID.randomUUID();var f=facility("Checked facility "+UUID.randomUUID(),region,"Township",null,null);
        long id=directory.save(null,f,admin);assertEquals("DIRECTORY_TESTING",directory.adminList(admin).stream().filter(x->x.id()==id).findFirst().orElseThrow().displayStatus());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->directory.publicFacility(id));
        var edit=directory.editForm(id,admin);assertEquals(f.getName(),edit.getName());assertEquals(f.getVerificationNote(),edit.getVerificationNote());assertFalse(edit.isPartner());
        f.setPartner(true);f.setPartnerHospitalId(partner.getId());f.setPartnerConfirmationNote("Synthetic agreement checked with facility.");directory.save(id,f,admin);var partnered=directory.adminList(admin).stream().filter(x->x.id()==id).findFirst().orElseThrow();assertEquals("PARTNER",partnered.displayStatus());assertEquals(partner.getName(),partnered.partnerHospitalName());
        f.setArchived(true);directory.save(id,f,admin);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->directory.publicFacility(id));assertTrue(directory.adminList(admin).stream().anyMatch(x->x.id()==id&&"ARCHIVED".equals(x.state())));
        var archived=directory.editForm(id,admin);assertTrue(archived.isArchived());assertTrue(archived.isPartner());assertEquals(partner.getId(),archived.getPartnerHospitalId());assertEquals(f.getPartnerConfirmationNote(),archived.getPartnerConfirmationNote());
        f.setArchived(false);f.setVerificationMethod("DIRECT_FACILITY");f.setSourceName(null);f.setSourceUrl(null);f.setVerificationNote("Synthetic direct verification, no public source URL.");directory.save(id,f,admin);assertNotNull(directory.adminList(admin).stream().filter(x->x.id()==id).findFirst().orElseThrow().verifiedAt());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->directory.publicFacility(id));
        assertThrows(IllegalArgumentException.class,()->directory.save(id,facility("Invalid",region,"Township",new BigDecimal("95"),new BigDecimal("1")),admin));
        var invalid=facility("Unsafe source",region,"Township",null,null);invalid.setSourceUrl("http://non-https.example");assertThrows(IllegalArgumentException.class,()->directory.save(null,invalid,admin));
    }
    @Test void sourcedBilingualHealthContentSearchPublishEditAndArchive()throws Exception{
        User admin=superAdmin();var adminItems=content.adminList(admin);Set<String> starterSlugs=Set.of("blood-type-and-care","before-donation","eligibility-faq","local-blood-service-guide");var seeded=adminItems.stream().filter(c->starterSlugs.contains(c.slug())).toList();assertEquals(starterSlugs,seeded.stream().map(PublicInformationService.Content::slug).collect(java.util.stream.Collectors.toSet()),"The four bilingual starter items should be present.");assertTrue(seeded.stream().filter(c->!c.type().equals("ANNOUNCEMENT")).allMatch(c->c.sourceName()!=null&&c.sourceUrl().startsWith("https://")),"Every health item must have an HTTPS source.");
        assertFalse(content.published("FAQ",null).isEmpty(),"FAQ category search should return the starter FAQ.");assertFalse(content.published(null,"eligibility").isEmpty(),"Text search should find eligibility guidance.");assertTrue(content.published(null,"not a matching phrase").isEmpty(),"A no-match search should be empty.");assertTrue(content.published(null,"%_").isEmpty(),"SQL wildcard characters must be searched literally.");
        String slug="t11-update-"+UUID.randomUUID();var f=announcement(slug);long id=content.save(null,f,admin);assertEquals("ANNOUNCEMENT",content.publicItem(slug,"ANNOUNCEMENT").type());assertEquals("မြန်မာစာသား",content.publicItem(slug,"ANNOUNCEMENT").bodyMy());
        f.setBodyEn("<img src=x onerror=alert(1)>");content.save(id,f,admin);mvc.perform(get("/announcements/"+slug)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("<img src=x onerror=alert(1)>")))).andExpect(content().string(org.hamcrest.Matchers.containsString("&lt;img")));
        mvc.perform(get("/health-information/local-blood-service-guide")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("who.int/publications")));
        mvc.perform(get("/health-information").param("q","availability")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("local-blood-service-guide")));
        content.archive(id,admin);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->content.publicItem(slug,"ANNOUNCEMENT"));assertFalse(content.published(null,null).stream().anyMatch(c->c.id()==id));assertTrue(content.adminList(admin).stream().anyMatch(c->c.id()==id&&!c.published()));
        mvc.perform(get("/announcements")).andExpect(status().isOk());mvc.perform(get("/health-information")).andExpect(status().isOk());
    }
    @Test void adminChangesRequireSuperAdminAndCsrfWhileAnonymousDiscoveryRemainsOpen()throws Exception{
        User admin=superAdmin();var f=facility("MVC facility "+UUID.randomUUID(),"MVC region","MVC township",null,null);
        mvc.perform(get("/admin/directory")).andExpect(status().is3xxRedirection());mvc.perform(get("/admin/public-content")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/hospitals")).andExpect(status().isOk());mvc.perform(get("/directory-policy")).andExpect(status().isOk());mvc.perform(get("/health-information")).andExpect(status().isOk());
        mvc.perform(post("/admin/directory").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")).param("name",f.getName())).andExpect(status().isForbidden());
        mvc.perform(post("/admin/directory").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN")).with(csrf()).param("name",f.getName()).param("region",f.getRegion()).param("township",f.getTownship()).param("address",f.getAddress()).param("phone",f.getPhone()).param("verificationMethod","OFFICIAL_SOURCE").param("sourceName",f.getSourceName()).param("sourceUrl",f.getSourceUrl()).param("verificationNote",f.getVerificationNote())).andExpect(status().is3xxRedirection());
        mvc.perform(get("/admin/public-content").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/admin/directory").session(session(admin)).with(user(admin.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/user/request-blood")).andExpect(status().is3xxRedirection());mvc.perform(get("/user/donate-blood")).andExpect(status().is3xxRedirection());verifyNoInteractions(mail);
    }
}
