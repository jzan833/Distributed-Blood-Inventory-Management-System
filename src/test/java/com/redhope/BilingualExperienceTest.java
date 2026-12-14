package com.redhope;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.redhope.config.*;
import com.redhope.controller.*;
import com.redhope.dto.*;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.enums.Role;
import com.redhope.handler.*;
import com.redhope.repository.*;
import com.redhope.service.*;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;

/** Real MVC, security filters and Thymeleaf, with synthetic service fixtures and no network/database. */
@SpringJUnitWebConfig(BilingualExperienceTest.Config.class)
class BilingualExperienceTest {
    @Configuration @EnableWebMvc
    @Import({UiConfiguration.class, UiLanguageController.class, SecurityConfig.class,
        CustomAuthenticationSuccessHandler.class, CustomLogoutSuccessHandler.class,
        PublicController.class, UserController.class, AdminController.class, HospitalController.class, TransferController.class,
        PublicInformationController.class,RequestWorkflowController.class,DonationWorkflowController.class,
        AccountPasswordController.class,AccountRecoveryController.class,UrgentNeedController.class,
        UserExperienceAdvice.class, UserExperienceController.class, NotificationController.class, SupportController.class})
    static class Config {
        @Bean SupportService support(){return mock(SupportService.class);}
        @Bean UserRepository users(){return mock(UserRepository.class);}
        @Bean HospitalRepository hospitals(){return mock(HospitalRepository.class);}
        @Bean TransferService transfers(){return mock(TransferService.class);}
        @Bean BloodRequestRepository requestRepository(){return mock(BloodRequestRepository.class);}
        @Bean BloodDonationRepository donationRepository(){return mock(BloodDonationRepository.class);}
        @Bean InventoryAdjustmentRepository adjustments(){return mock(InventoryAdjustmentRepository.class);}
        @Bean OperationsService operations(){return mock(OperationsService.class);}
        @Bean DashboardService dashboard(){return mock(DashboardService.class);}
        @Bean BloodRequestService requests(){return mock(BloodRequestService.class);}
        @Bean DonationService donations(){return mock(DonationService.class);}
        @Bean AuthService auth(){return mock(AuthService.class);}
        @Bean HospitalService hospitalService(){return mock(HospitalService.class);}
        @Bean UserService userService(){return mock(UserService.class);}
        @Bean InventoryService inventory(){return mock(InventoryService.class);}
        @Bean RequestEvidenceService evidence(){return mock(RequestEvidenceService.class);}
        @Bean NotificationOutboxService notifications(){return mock(NotificationOutboxService.class);}
        @Bean UserOverviewService overview(){return mock(UserOverviewService.class);}
        @Bean AccountMailQueue accountMailQueue(){return mock(AccountMailQueue.class);}
        @Bean UrgentNeedService needs(){return mock(UrgentNeedService.class);}
        @Bean PublicInformationService information(){return mock(PublicInformationService.class);}
        @Bean PublicDirectoryService directory(){return mock(PublicDirectoryService.class);}
        @Bean AccountMailService accountMail(){return mock(AccountMailService.class);}
        @Bean PasswordResetService passwordReset(){return mock(PasswordResetService.class);}
        @Bean OperatorAccountService operator(){return mock(OperatorAccountService.class);}
        @Bean LocationService locations(){return mock(LocationService.class);}
        @Bean jakarta.persistence.EntityManagerFactory entityManagerFactory(){return mock(jakarta.persistence.EntityManagerFactory.class);}
        @Bean ResourceBundleMessageSource messageSource(){var source=new ResourceBundleMessageSource();source.setBasename("messages");source.setDefaultEncoding("UTF-8");source.setFallbackToSystemLocale(false);return source;}
        @Bean SpringResourceTemplateResolver templateResolver(){var resolver=new SpringResourceTemplateResolver();resolver.setPrefix("classpath:/templates/");resolver.setSuffix(".html");resolver.setCharacterEncoding("UTF-8");resolver.setTemplateMode("HTML");return resolver;}
        @Bean SpringTemplateEngine templateEngine(){var engine=new SpringTemplateEngine();engine.setTemplateResolver(templateResolver());return engine;}
        @Bean ThymeleafViewResolver viewResolver(){var resolver=new ThymeleafViewResolver();resolver.setTemplateEngine(templateEngine());resolver.setCharacterEncoding("UTF-8");return resolver;}
    }
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users; @Autowired HospitalRepository hospitals;
    @Autowired BloodRequestRepository requestRepository;
    @Autowired DashboardService dashboard; @Autowired BloodRequestService requests;
    @Autowired DonationService donations; @Autowired PublicDirectoryService directory;
    @Autowired PublicInformationService information;
    @Autowired UrgentNeedService needs;
    @Autowired OperatorAccountService operator;
    @Autowired PasswordResetService passwordReset;
    @Autowired NotificationOutboxService notifications;
    @Autowired LocationService locations;
    @Autowired UserOverviewService overview;
    MockMvc mvc; User actor; Hospital hospital;
    Path evidence=Path.of("target/t12-rendered");
    @BeforeEach void setup() throws Exception {
        reset(users,hospitals,requestRepository,dashboard,requests,donations,directory,information,needs,operator,passwordReset,notifications,overview);
        actor=new User();actor.setId(120L);actor.setEmail("t12@example.test");actor.setFullName("Synthetic Tester");actor.setPhone("0900000012");actor.setBloodType(BloodType.O_POSITIVE);actor.setRole(Role.ROLE_USER);actor.setStatus(UserStatus.ACTIVE);actor.setPassword("synthetic-hash");
        hospital=new Hospital();hospital.setId(12L);hospital.setName("Synthetic <hospital>");hospital.setCity("Test city");hospital.setStatus(HospitalStatus.ACTIVE);
        actor.setHospitalId(12L);
        var operations = context.getBean(OperationsService.class);
        reset(operations);
        var sample = new HashMap<String,Object>();
        var today = LocalDate.of(2026,12,14);
        for (String field : List.of("requestCount","appointments","checks","inbox","alerts","donationCount",
                "cancelCount","requestWaiting","requestsTotal","donationsTotal")) sample.put(field,2);
        sample.put("today",today);
        sample.put("days",List.of(new OperationsService.Day(today,2,3,1,1)));
        sample.put("peak",3);
        sample.put("stock",List.of(new OperationsService.Stock("A+",0,2,0)));
        sample.put("stockMax",3);
        sample.put("schedule",List.of(Map.of("id",51,"preferred_time","12:30")));
        sample.put("review",List.of(Map.of("id",50,"blood_type","O+","quantity",2,
                "urgency","HIGH","needed_date",today,"cancellation_requested",true)));
        sample.put("urgent",List.of(Map.of("phase","PUBLISHED","total",2)));
        when(operations.hospital(any(),anyInt(),any(),any())).thenReturn(sample);
        var network = new HashMap<String,Object>();
        for (String field : List.of("requestCount","donationCount","alerts","usersCount","failed","requestsTotal","donationsTotal")) network.put(field,2);
        network.put("days",sample.get("days"));
        network.put("today",today);
        network.put("peak",3);
        network.put("sites", List.of(hospital));
        network.put("siteCount",1);
        network.put("ACTIVE",1);
        network.put("work",List.of(Map.of("id",12,"name",hospital.getName(),"req",2,"don",3,"low_count",1)));
        when(operations.history(any(),isNull())).thenReturn(List.of(Map.of("actor_id",1,"operation","DIRECTORY_PUBLISHED",
                "target_id",12,"reason","<verified>","created_at",today)));
        when(operations.reports(any(),any(),any(),any(),any(),any(),anyInt())).thenReturn(
                Map.of("sites",List.of(hospital),"regions",List.of("Bago"),"kind","TRANSFERS",
                    "page",1,"more",true,"total",55L,"rows",List.of(Map.of("id",7,"stamp","2026-12-14",
                        "site","<Sender>","destination","Receiver","phase","SHIPPED"))));
        when(operations.network(any(),anyInt(),any(),any(),any(),any())).thenReturn(network);
        when(users.findByEmail(actor.getEmail())).thenReturn(Optional.of(actor));
        when(hospitals.findById(12L)).thenReturn(Optional.of(hospital));
        var destination = mock(HospitalRepository.Destination.class);
        when(destination.getId()).thenReturn(12L);
        when(destination.getName()).thenReturn("Bago General Hospital");
        when(destination.getCity()).thenReturn("Bago");
        when(destination.getAddress()).thenReturn("Yone Gyi Ward, Bago");
        when(destination.getPhone()).thenReturn("052-21511");
        when(destination.getStatus()).thenReturn("PENDING");
        when(requests.applicationDestinations()).thenReturn(List.of(destination));
        when(dashboard.getEligibility(any())).thenAnswer(i->new EligibilityDTO(i.getArgument(0)));
        when(dashboard.getStatusStepperData(any())).thenReturn(new StepperStatusDTO(0,"",false,""));
        when(users.findByRole(eq(Role.ROLE_USER),any())).thenReturn(new PageImpl<>(List.of()));
        when(directory.search(any(),any(),any(),any(),any())).thenReturn(List.of());
        var article=new PublicInformationService.Content(12,"synthetic-guide","GUIDE","Synthetic guide","စမ်းသပ်လမ်းညွှန်","Synthetic summary","စမ်းသပ်အကျဉ်းချုပ်","Synthetic body <escaped>","စမ်းသပ်အကြောင်းအရာ","Official source","https://www.who.int/",true,0,java.time.LocalDateTime.now());
        when(information.featured()).thenReturn(List.of(article));
        when(directory.gallery()).thenReturn(GovernmentFacilityCatalog.facilities());
        when(information.published(any(),any())).thenReturn(List.of(article));
        when(information.publicHealthItem("synthetic-guide")).thenReturn(article);
        when(information.publicItem("synthetic-guide","ANNOUNCEMENT")).thenReturn(article);
        when(needs.active()).thenReturn(List.of(new UrgentNeedService.Need(12,12,"Synthetic hospital","0900000012","Synthetic address",BloodType.O_POSITIVE,2,LocalDate.now().plusDays(1),"Synthetic public message","REGION","Test region",null,24,"PUBLISHED",java.time.LocalDateTime.now(),java.time.LocalDateTime.now().plusDays(1),null,1)));
        when(needs.now()).thenReturn(java.time.LocalDateTime.now());
        var publicNeed=needs.active().getFirst();
        when(needs.publicNeed(12)).thenReturn(publicNeed);
        var request=new BloodRequest();request.setId(12L);request.setHospital(hospital);request.setRequester(actor);request.setBloodType(BloodType.O_POSITIVE);request.setStatus(RequestStatus.PENDING);request.setUrgency(Urgency.NORMAL);request.setRequestedAt(java.time.LocalDateTime.now());request.setQuantity(2);request.setForSelf(true);request.setRegion("Synthetic region");request.setContactPhone(actor.getPhone());request.setMedicalReason("Synthetic reason");request.setNeededDate(LocalDate.now().plusDays(1));
        var donation=new BloodDonation();donation.setId(12L);donation.setHospital(hospital);donation.setDonor(actor);donation.setStatus(DonationStatus.PENDING);donation.setRequestedAt(java.time.LocalDateTime.now());donation.setPreferredDate(LocalDate.now().plusDays(1));donation.setPreferredTime(java.time.LocalTime.of(9,30));donation.setCheckResult(DonationCheckResult.AWAITING);
        when(requests.getVisibleRequest(eq(12L),any())).thenReturn(request);
        when(donations.getVisibleDonation(eq(12L),any())).thenReturn(donation);
        when(requests.getUserRequests(any())).thenReturn(List.of(request));
        when(donations.getUserDonations(any())).thenReturn(List.of(donation));
        when(overview.overview(any())).thenReturn(new UserOverviewService.Overview(List.of(request),List.of(donation),null,0));
        when(notifications.unreadCount(any())).thenReturn(127L);
        var item = new NotificationOutboxService.Item(12,NotificationOutboxService.Kind.REQUEST,12,"PENDING",null,"en",java.time.LocalDateTime.now(),null,"PENDING");
        when(notifications.inbox(any())).thenReturn(List.of(item));
        when(notifications.preview(any())).thenReturn(List.of(item));
        when(notifications.preferences(any())).thenReturn(new NotificationOutboxService.Preferences(false,true,"en"));
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
            .defaultRequest(get("/").sessionAttr("REDHOPE_CREDENTIAL_VERSION",AuthenticatedAccount.fingerprint(actor.getPassword()))).build();
        Files.createDirectories(evidence);
    }
    @Test void supportPagesAndPrivateInputs() throws Exception {
        var support = context.getBean(SupportService.class);
        reset(support);
        var ticket = Map.<String,Object>of("id",7L,"owner_id",120L,"topic","WEBSITE","answered",true,"updated_at","today");
        when(support.tickets(any())).thenReturn(List.of(ticket));
        when(support.conversation(any(),eq(7L))).thenReturn(Map.of("ticket",ticket,"messages",
                List.of(Map.of("action","REPLY","response","<synthetic>","created_at","today"))));
        for (String lang : List.of("en","my")) {
            for (var role : Map.of("user","USER","hospital","HOSPITAL_ADMIN","admin","SUPER_ADMIN").entrySet()) {
                String path = "/"+role.getKey()+"/support";
                render(path,lang,role.getValue(),role.getKey()+"-support");
                String html = render(path+"/7",lang,role.getValue(),role.getKey()+"-thread");
                Assertions.assertTrue(html.contains("&lt;synthetic&gt;") && html.contains("_csrf"));
                Assertions.assertEquals(role.getKey().equals("admin"),html.contains("<textarea"));
            }
        }
        actor.setRole(Role.ROLE_USER);
        var owner = user(actor.getEmail()).roles("USER");
        String form = "application/x-www-form-urlencoded";
        mvc.perform(post("/user/support").with(owner).contentType(form).param("choice","WEBSITE"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/user/support").with(owner).with(csrf()).contentType(form)
                .param("choice","ACCOUNT").param("evidence","synthetic")).andExpect(status().isBadRequest());
        mvc.perform(post("/user/support/7").with(owner).with(csrf()).contentType(form)
                .param("choice","synthetic record")).andExpect(status().isBadRequest());
        mvc.perform(multipart("/user/support").file("file",new byte[]{1}).with(owner).with(csrf()))
                .andExpect(status().isUnsupportedMediaType());
        verify(support,never()).open(any(),any());
        verify(support,never()).followUp(any(),anyLong(),any());
        mvc.perform(post("/user/support").with(owner).with(csrf()).contentType(form).param("choice","ACCOUNT"))
                .andExpect(status().is3xxRedirection());
        verify(support).open(actor,SupportService.Topic.ACCOUNT);
    }

    @Test void superAdminCannotMakeClinicalDecisionsOrReadEvidence() throws Exception {
        actor.setRole(Role.ROLE_SUPER_ADMIN);
        var admin = user(actor.getEmail()).roles("SUPER_ADMIN");
        for (String role : List.of("user","hospital")) {
            mvc.perform(get("/"+role+"/requests/7/evidence/file").with(admin)).andExpect(status().isForbidden());
            for (String flow : List.of("requests","donations")) {
                mvc.perform(post("/"+role+"/"+flow+"/7/cancel").with(admin).with(csrf())).andExpect(status().isForbidden());
                mvc.perform(post("/hospital/"+flow+"/7/approve").with(admin).with(csrf())).andExpect(status().isForbidden());
            }
        }
    }

    String render(String path,String lang,String role,String name)throws Exception {
        var request=get(path).param("lang",lang);
        if(role!=null){actor.setRole(Role.valueOf("ROLE_"+role));request.with(user(actor.getEmail()).roles(role));}
        var response=mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
        String html=response.getContentAsString(StandardCharsets.UTF_8);
        Assertions.assertFalse(java.util.regex.Pattern.compile("\\?\\?[A-Za-z][\\w.]*_(en|my)\\?\\?").matcher(html).find(),"Missing message on "+path);
        if (!path.equals("/user/notification-preview")) {
            Assertions.assertTrue(html.contains("lang=\""+lang+"\""));
            Assertions.assertTrue(html.contains("data-language=\"en\""));
        }
        Files.writeString(evidence.resolve(name+"-"+lang+".html"),html);
        return html;
    }
    @Test void transferPageAndCsrf() throws Exception {
        var service = context.getBean(TransferService.class);
        var issue = new com.redhope.repository.TransferRepository.Transfer(8,11,12,BloodType.O_POSITIVE,2,"ISSUE",12L,12L,4);
        when(service.page(actor.getEmail())).thenReturn(Map.of("site",12L,"sites",List.of(hospital),
                "types",BloodType.values(),"transfers",List.of(issue),"events",Map.of(8L,List.of(
                Map.of("created_at","now","hospital_id",11L,"operation","REPORT","stock_delta",0,"note","<damage>")))));
        actor.setRole(Role.ROLE_HOSPITAL_ADMIN);
        var admin = user(actor.getEmail()).roles("HOSPITAL_ADMIN");
        mvc.perform(get("/hospital/transfers").param("lang","my").with(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("လက်ကျန်ပြင်ပြီး ဖြေရှင်းရန်")))
                .andExpect(content().string(containsString("စစ်ဆေးနေသည်")));
        mvc.perform(get("/hospital/transfers").with(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;damage&gt;")))
                .andExpect(content().string(containsString("ADJUST")))
                .andExpect(content().string(containsString("_csrf")));
        mvc.perform(post("/hospital/transfers/8").with(admin)).andExpect(status().isForbidden());
        mvc.perform(post("/hospital/transfers/8").with(admin).with(csrf()).param("revision","4")
                .param("action","ADJUST").param("quantity","1").param("note","damage"))
                .andExpect(redirectedUrl("/hospital/transfers"));
        verify(service).act(actor.getEmail(),8,4,TransferService.Action.ADJUST,1,null,"damage");
    }

    @Test void administrativeQueuesAndFallbacks() throws Exception {
        for (String lang : List.of("en","my")) {
            String home=render("/hospital/dashboard",lang,"HOSPITAL_ADMIN","hospital-dashboard");
            Assertions.assertTrue(home.contains("/hospital/requests/50") && home.contains("/hospital/donations/51"));
            Assertions.assertFalse(home.contains("/admin/users"));
            if (lang.equals("my")) Assertions.assertTrue(home.contains("လက်ရှိလုပ်ဆောင်ရန်"));
            String report = render("/admin/reports",lang,"SUPER_ADMIN","ops-reports");
            Assertions.assertTrue(report.contains("&lt;Sender&gt;") && report.contains("Receiver")
                    && report.contains("page=2") && report.contains("page=0"));
            Assertions.assertTrue(render("/admin/activity",lang,"SUPER_ADMIN","ops-history").contains("&lt;verified&gt;"));
            String network=render("/admin/dashboard",lang,"SUPER_ADMIN","admin-dashboard");
            Assertions.assertTrue(network.contains("siteId=12") && network.contains("&lt;hospital&gt;"));
            Assertions.assertFalse(network.contains("/hospital/requests/"));
            render("/hospital/requests?type=A_POSITIVE&urgency=HIGH",lang,"HOSPITAL_ADMIN","ops-requests");
            render("/hospital/donations?date=2026-12-14",lang,"HOSPITAL_ADMIN","ops-donations");
            render("/admin/hospitals",lang,"SUPER_ADMIN","ops-hospitals");
            when(context.getBean(InventoryAdjustmentRepository.class).findAllByOrderByCreatedAtDescIdDesc(any()))
                    .thenReturn(new PageImpl<>(List.of()));
            render("/hospital/inventory",lang,"HOSPITAL_ADMIN","ops-stock");
            render("/hospital/urgent-needs",lang,"HOSPITAL_ADMIN","ops-urgent");
            render("/hospital/urgent-needs/new",lang,"HOSPITAL_ADMIN","ops-new");
            render("/admin/directory",lang,"SUPER_ADMIN","ops-directory");
            render("/admin/directory/new",lang,"SUPER_ADMIN","ops-facility");
            render("/admin/public-content",lang,"SUPER_ADMIN","ops-content");
            render("/admin/public-content/new",lang,"SUPER_ADMIN","ops-article");
            render("/admin/notification-deliveries",lang,"SUPER_ADMIN","ops-mail");
            render("/admin/inventory-adjustments",lang,"SUPER_ADMIN","ops-audit");
            render("/admin/hospitals/12/location",lang,"SUPER_ADMIN","ops-location");
            render("/admin/users",lang,"SUPER_ADMIN","ops-users");
        }
        when(context.getBean(OperationsService.class).hospital(any(),anyInt(),any(),any()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("internal"));
        String failure=render("/hospital/dashboard","en","HOSPITAL_ADMIN","ops-error");
        Assertions.assertTrue(failure.contains("ops.error") && !failure.contains("ops-stats"));
        actor.setHospitalId(null);
        mvc.perform(get("/hospital/dashboard").with(user(actor.getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isForbidden());
    }

    @Test void publicPagesRenderBothLanguagesAndCookiePersists()throws Exception {
        for(String lang:List.of("en","my")){
            String home=render("/",lang,null,"home");
            Assertions.assertTrue(home.contains(lang.equals("en")?"Care in three steps":"အဆင့်"));
            for(String route:List.of("login","signup","hospitals","health-information","announcements","directory-policy"))render("/"+route,lang,null,route);
            render("/health-information/synthetic-guide",lang,null,"health-detail");
            var result=mvc.perform(get("/ui/language").param("lang",lang)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.['nav.hospitals']").exists()).andReturn();
            Files.writeString(evidence.resolve("labels-"+lang+".json"),result.getResponse().getContentAsString(StandardCharsets.UTF_8));
            var cookie=result.getResponse().getCookie("redhope-language");Assertions.assertNotNull(cookie);Assertions.assertEquals(lang,cookie.getValue());Assertions.assertTrue(cookie.isHttpOnly());
            mvc.perform(get("/login").cookie(cookie)).andExpect(content().string(containsString("lang=\""+lang+"\"")));
        }
        mvc.perform(get("/ui/language").param("lang","fr")).andExpect(status().isOk()).andExpect(cookie().doesNotExist("redhope-language"));
    }
    @Test void formsAndRoleDashboardsRenderBothLanguagesWithEscaping()throws Exception {
        for(String lang:List.of("en","my")){
            String request=render("/user/request-blood",lang,"USER","request");
            Assertions.assertTrue(request.contains("Bago General Hospital"));
            Assertions.assertFalse(request.contains("form.evidence.notice"));
            Assertions.assertTrue(request.contains("data-step=\"2\""));Assertions.assertTrue(request.contains("name=\"_csrf\""));
            render("/user/donate-blood",lang,"USER","donation");
            render("/user/dashboard",lang,"USER","user-dashboard");
            render("/user/history",lang,"USER","history");
            render("/user/requests/12",lang,"USER","request-detail");
            render("/user/donations/12",lang,"USER","donation-detail");
            render("/hospital/dashboard",lang,"HOSPITAL_ADMIN","hospital-dashboard");
            render("/admin/dashboard",lang,"SUPER_ADMIN","admin-dashboard");
        }
    }
    @Test void serverValidationRetainsEntriesWithoutCreatingWorkflows()throws Exception {
        for(String lang:List.of("en","my")){
            actor.setRole(Role.ROLE_USER);
            var result=mvc.perform(post("/user/requests").with(user(actor.getEmail()).roles("USER")).with(csrf()).cookie(new Cookie("redhope-language",lang))
                .param("contactPhone","0900000012").param("region","Synthetic region").param("medicalReason","Synthetic <reason>").param("quantity","0"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("bloodRequestDTO","quantity")).andReturn();
            String html=result.getResponse().getContentAsString(StandardCharsets.UTF_8);
            Assertions.assertTrue(html.contains("Synthetic &lt;reason&gt;"));Assertions.assertTrue(html.contains("Synthetic region"));
            Assertions.assertTrue(html.contains("Bago General Hospital"));
            Assertions.assertFalse(html.contains("u-hospital-references"));
            Assertions.assertTrue(html.contains("data-server-errors=\"true\""));Files.writeString(evidence.resolve("request-error-"+lang+".html"),html);
            mvc.perform(post("/user/donations").with(user(actor.getEmail()).roles("USER")).with(csrf()).param("hospitalId","12").param("preferredDate",LocalDate.now().plusDays(1).toString()).param("preferredTime","09:30").param("healthChecklistPassed","false"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("donationDTO","healthChecklistPassed"));
        }
        verify(requests,never()).submitDirectoryRequest(any(),any());verify(donations,never()).submitDirectoryDonation(any(),any());
    }
    @Test void donationIntervalAndAccessBoundariesRemainEnforced()throws Exception {
        actor.setLastDonationDate(LocalDate.now().minusDays(89));
        String html=render("/user/donate-blood","en","USER","donation-locked");Assertions.assertFalse(html.contains("data-step-form"));
        Assertions.assertTrue(html.contains("data-i18n=\"u.days.left\"") && html.contains(LocalDate.now().plusDays(1).toString()));
        Assertions.assertTrue(html.contains("href=\"/health-information\""));
        actor.setLastDonationDate(LocalDate.now().minusDays(90));html=render("/user/donate-blood","en","USER","donation-boundary");Assertions.assertTrue(html.contains("data-step-form"));
        actor.setLastDonationDate(LocalDate.now().minusDays(91));
        Assertions.assertTrue(render("/user/donate-blood","en","USER","donation-after-boundary").contains("data-step-form"));
        mvc.perform(get("/user/request-blood")).andExpect(status().is3xxRedirection());
        actor.setRole(Role.ROLE_HOSPITAL_ADMIN);mvc.perform(get("/user/request-blood").with(user(actor.getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isForbidden());
        actor.setRole(Role.ROLE_SUPER_ADMIN);mvc.perform(get("/user/donate-blood").with(user(actor.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isForbidden());
        actor.setRole(Role.ROLE_USER);mvc.perform(post("/user/requests").with(user(actor.getEmail()).roles("USER"))).andExpect(status().isForbidden());
    }
    @Test void messageCatalogHasCompleteMatchingKeysAndNoBlankLabels()throws Exception {
        var english=new Properties();var burmese=new Properties();
        try(var reader=Files.newBufferedReader(Path.of("src/main/resources/messages.properties"))){english.load(reader);}
        try(var reader=Files.newBufferedReader(Path.of("src/main/resources/messages_my.properties"))){burmese.load(reader);}
        Assertions.assertEquals(english.keySet(),burmese.keySet());
        for(String key:english.stringPropertyNames()){Assertions.assertFalse(english.getProperty(key).isBlank(),key);Assertions.assertFalse(burmese.getProperty(key).isBlank(),key);}
    }
    @Test void userShellInboxPreferencesAndProfileRenderWithoutDuplicatedIdentity() throws Exception {
        for (String lang : List.of("en","my")) {
            when(locations.saved(actor)).thenReturn(List.of(new LocationService.SavedFacility(42,"Clinic A","Clinic B")));
            String home=render("/user/dashboard",lang,"USER","user-dashboard");
            Assertions.assertTrue(home.contains("/user/saved-hospitals/42"));
            Assertions.assertTrue(home.contains("/hospitals/42"));
            Assertions.assertTrue(home.contains("class=\"u-topbar\""));
            Assertions.assertFalse(home.contains("id=\"userNav\""));
            Assertions.assertTrue(home.contains("99+"));
            Assertions.assertTrue(home.contains("Self-reported") || home.contains("မိမိဖော်ပြချက်"));
            render("/user/notifications",lang,"USER","inbox");
            render("/user/notification-settings",lang,"USER","preferences");
            String profile=render("/user/alert-profile",lang,"USER","profile");
            for(String field : List.of("fullName","phone","city","region","bloodType"))
                Assertions.assertTrue(profile.contains("name=\""+field+"\""));
            String preview=render("/user/notification-preview",lang,"USER","notification-preview");
            Assertions.assertTrue(preview.contains("data-preview-count=\"127\""));
            mvc.perform(get("/user/notification-preview").with(user(actor.getEmail()).roles("USER")))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
            verify(notifications,never()).markRead(anyLong(),any());
            actor.setRole(Role.ROLE_HOSPITAL_ADMIN);
            String shared=render("/hospital/notifications",lang,"HOSPITAL_ADMIN","hospital-inbox");
            Assertions.assertFalse(shared.contains("class=\"u-topbar\""));
            Assertions.assertTrue(shared.contains("rh-admin-header"));
            Assertions.assertTrue(shared.contains("href=\"/hospital/inventory\""));
            Assertions.assertFalse(shared.contains("href=\"/admin/hospitals\""));
            render("/hospital/notification-settings",lang,"HOSPITAL_ADMIN","hospital-preferences");
            render("/admin/notification-settings",lang,"SUPER_ADMIN","admin-preferences");
        }
        actor.setRole(Role.ROLE_USER);actor.setFullName("မ");actor.setBloodType(null);
        render("/user/dashboard","my","USER","user-short-name");
        actor.setFullName("မြန်မာအသုံးပြုသူ အမည်ရှည် စမ်းသပ်ခြင်း ".repeat(5));
        render("/user/dashboard","my","USER","user-long-name");
        when(overview.overview(any())).thenReturn(new UserOverviewService.Overview(List.of(),List.of(),null,0));
        when(notifications.inbox(any())).thenReturn(List.of());
        when(notifications.preview(any())).thenReturn(List.of());
        when(notifications.unreadCount(any())).thenReturn(0L);
        when(requests.getUserRequests(any())).thenReturn(List.of());when(donations.getUserDonations(any())).thenReturn(List.of());
        for(String lang:List.of("en","my")) {
            render("/user/dashboard",lang,"USER","user-empty");render("/user/history",lang,"USER","history-empty");
            render("/user/notifications",lang,"USER","inbox-empty");render("/user/notification-preview",lang,"USER","notification-empty");
        }
    }
    @Test void mixedHistoryRetainsSubmittedTimeAndSeparatesPendingCancellationAndMissingChecks() throws Exception {
        var submitted = LocalDate.now().atTime(11, 0);
        var request = requests.getVisibleRequest(12L,actor);
        request.setStatus(RequestStatus.APPROVED);
        request.setCancellationRequested(true);
        request.setRequestedAt(submitted.minusMinutes(1));
        var visits = new ArrayList<BloodDonation>();
        for (int i = 0; i < 11; i++) {
            var visit = new BloodDonation();
            visit.setId(101L + i);
            visit.setHospital(hospital);
            visit.setDonor(actor);
            visit.setStatus(DonationStatus.COMPLETED);
            visit.setRequestedAt(submitted.minusMinutes(2L * i));
            visit.setCompletedAt(submitted.plusMinutes(1));
            visit.setCheckResult(null);
            visits.add(visit);
        }
        when(donations.getUserDonations(actor)).thenReturn(visits);
        for (String lang : List.of("my", "en")) {
            String html = render("/user/history", lang, "USER", "history-mixed");
            Assertions.assertTrue(html.contains("data-status=\"CANCELLATION_REQUESTED\""));
            Assertions.assertTrue(html.contains("data-i18n=\"check.NOT_RECORDED\""));
            Assertions.assertTrue(html.contains("data-i18n=\"u.unset\""));
            Assertions.assertFalse(html.contains("data-i18n=\"check.PASSED\""));
            Assertions.assertTrue(html.contains("data-submitted=\"" + submitted + "\""));
        }
    }

    @Test void validPlainFormPostsBindAllFieldsAndRedirectToTheNewPersonalDetails() throws Exception {
        var savedRequest = requests.getVisibleRequest(12L,actor);
        var savedDonation = donations.getVisibleDonation(12L,actor);
        when(requests.submitDirectoryRequest(any(), eq(actor))).thenReturn(savedRequest);
        when(donations.submitDirectoryDonation(any(), eq(actor))).thenReturn(savedDonation);
        mvc.perform(post("/user/requests").with(user(actor.getEmail()).roles("USER")).with(csrf())
                .param("hospitalId","12").param("contactPhone",actor.getPhone()).param("forSelf","true")
                .param("region","Synthetic region").param("medicalReason","Synthetic reason").param("quantity","2")
                .param("bloodType","O_POSITIVE").param("urgency","NORMAL").param("neededDate",LocalDate.now().toString())
                .param("departmentOrOrganizationName","Synthetic department").param("departmentContactPhone","01-222222"))
                .andExpect(redirectedUrl("/user/requests/12"));
        verify(requests).submitDirectoryRequest(argThat(dto -> "Synthetic department".equals(dto.getDepartmentOrOrganizationName())
                && "01-222222".equals(dto.getDepartmentContactPhone()) && actor.getPhone().equals(dto.getContactPhone())),eq(actor));
        mvc.perform(post("/user/donations").with(user(actor.getEmail()).roles("USER")).with(csrf())
                .param("hospitalId","12").param("preferredDate",LocalDate.now().plusDays(1).toString())
                .param("preferredTime","09:30").param("healthChecklistPassed","true"))
                .andExpect(redirectedUrl("/user/donations/12"));
        verify(donations).submitDirectoryDonation(argThat(dto -> Boolean.TRUE.equals(dto.getHealthChecklistPassed())),eq(actor));
    }

    @Test void everyPrivateStatusRendersAndRoleActionsRemainSeparated() throws Exception {
        var request=requests.getVisibleRequest(12L,actor);
        var donation=donations.getVisibleDonation(12L,actor);
        var event = new RequestEvent();
        event.setAction("INFORMATION_REQUESTED");
        event.setReason("Synthetic <private> message");
        when(requests.getTimeline(12L, actor)).thenReturn(List.of(event));
        for(String lang:List.of("en","my")) {
            for(RequestStatus status:RequestStatus.values()) {
                request.setStatus(status);
                String html=render("/user/requests/12",lang,"USER","request-"+status.name().toLowerCase().replace('_','-'));
                Assertions.assertFalse(html.contains("/hospital/requests/12/approve"));
                Assertions.assertTrue(html.contains("Synthetic &lt;private&gt; message"));
                Assertions.assertEquals(status==RequestStatus.INFORMATION_REQUESTED,html.contains("/user/requests/12/respond"));
            }
            request.setStatus(RequestStatus.APPROVED);request.setCancellationRequested(true);
            String cancelled=render("/user/requests/12",lang,"USER","request-cancellation");
            Assertions.assertTrue(cancelled.contains("legacy.ed819797ae13"));
            Assertions.assertFalse(cancelled.contains("/user/requests/12/cancel"));
            request.setCancellationRequested(false);
            for(DonationStatus status:DonationStatus.values()) {
                donation.setStatus(status);donation.setProposedDate(LocalDate.now().plusDays(2));donation.setProposedTime(java.time.LocalTime.of(11,0));
                String html=render("/user/donations/12",lang,"USER","donation-"+status.name().toLowerCase().replace('_','-'));
                Assertions.assertFalse(html.contains("/hospital/donations/12/check"));
                Assertions.assertEquals(status==DonationStatus.COMPLETED,html.contains("data-i18n=\"u.check\""));
                Assertions.assertEquals(status==DonationStatus.ALTERNATIVE_PROPOSED,html.contains("/user/donations/12/accept"));
            }
            donation.setStatus(DonationStatus.ALTERNATIVE_PROPOSED);
            donation.setProposedDate(LocalDate.now().minusDays(1));
            String expired=render("/user/donations/12",lang,"USER","donation-expired-offer");
            Assertions.assertFalse(expired.contains("/user/donations/12/accept"));
            Assertions.assertTrue(expired.contains("data-i18n=\"u.detail.unavailable\""));
            donation.setStatus(DonationStatus.COMPLETED);
            for(DonationCheckResult check:DonationCheckResult.values()) {
                donation.setCheckResult(check);render("/user/donations/12",lang,"USER","donation-check-"+check.name().toLowerCase().replace('_','-'));
            }
        }
        actor.setRole(Role.ROLE_HOSPITAL_ADMIN);request.setStatus(RequestStatus.PENDING);donation.setStatus(DonationStatus.PENDING);
        var stock=new BloodInventory();stock.setUnitsAvailable(5);stock.setUnitsReserved(0);stock.setBloodType(BloodType.O_POSITIVE);
        when(context.getBean(InventoryService.class).getInventoryForHospital(hospital)).thenReturn(List.of(stock));
        for(String lang:List.of("en","my")) {
            Assertions.assertTrue(render("/hospital/requests/12",lang,"HOSPITAL_ADMIN","hospital-request-detail").contains("/hospital/requests/12/approve"));
            Assertions.assertTrue(render("/hospital/donations/12",lang,"HOSPITAL_ADMIN","hospital-donation-detail").contains("/hospital/donations/12/approve"));
        }
    }
    @Test void previewRejectsOtherRolesAndReadRetainsCsrfAndOwnerChecks() throws Exception {
        mvc.perform(get("/user/notification-preview")).andExpect(status().is3xxRedirection());
        for(String role:List.of("HOSPITAL_ADMIN","SUPER_ADMIN")) {
            actor.setRole(Role.valueOf("ROLE_"+role));
            mvc.perform(get("/user/notification-preview").with(user(actor.getEmail()).roles(role))).andExpect(status().isForbidden());
        }
        actor.setRole(Role.ROLE_USER);
        mvc.perform(post("/user/notifications/12/read").with(user(actor.getEmail()).roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(post("/user/notifications/12/read").with(user(actor.getEmail()).roles("USER")).with(csrf())).andExpect(status().is3xxRedirection());
        verify(notifications).markRead(12L,actor);
        doThrow(new org.springframework.security.access.AccessDeniedException("Notification is private.")).when(notifications).markRead(99L,actor);
        mvc.perform(post("/user/notifications/99/read").with(user(actor.getEmail()).roles("USER")).with(csrf())).andExpect(status().isForbidden());
    }
    PublicDirectoryService.Facility facility(String method,Long partner,String partnerName) {
        return new PublicDirectoryService.Facility(12,"Synthetic <facility>","Test city","Test region","Test township","Synthetic address","0900000012",null,null,method,
            method.equals("DIRECT_FACILITY")?null:"Official source",method.equals("DIRECT_FACILITY")?null:"https://www.who.int/","Synthetic check",java.time.LocalDateTime.of(2026,12,1,12,0),"PUBLISHED",partner,partnerName,null,null);
    }
    void save(String name,String lang,MvcResult result)throws Exception {
        Files.writeString(evidence.resolve(name+"-"+lang+".html"),result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
    @Test void publicAccountPagesStatesAndSecureBoundaries()throws Exception {
        for(String lang:List.of("en","my")) {
            var f=facility("DIRECT_FACILITY",null,null);
            when(directory.search(any(),any(),any(),any(),any())).thenReturn(List.of(f));
            when(directory.publicFacility(12)).thenReturn(f);
            String list=render("/hospitals",lang,null,"hospitals-filled");
            Assertions.assertTrue(list.contains("Synthetic &lt;facility&gt;"));
            Assertions.assertTrue(list.contains("2026-12-01"));
            Assertions.assertTrue(list.contains("public.checked.direct"));
            String detail=render("/hospitals/12",lang,null,"facility");
            Assertions.assertFalse(detail.contains("href=\"/user/request-blood\"><span data-i18n=\"legacy.17c288e85bb7\""));
            for(String route:List.of("forgot-password","account/password","account/recovery","urgent-needs"))render("/"+route,lang,null,route.replace('/','-'));
            render("/urgent-needs/12",lang,null,"urgent-detail");
            Assertions.assertTrue(render("/urgent-needs/12",lang,null,"urgent-detail").contains(java.time.ZoneId.systemDefault().getId()));
            save("login-error",lang,mvc.perform(get("/login").param("error","").param("lang",lang)).andExpect(status().isOk()).andReturn());
            var invalid=mvc.perform(post("/signup").with(csrf()).cookie(new Cookie("redhope-language",lang)).param("fullName","Synthetic Name").param("email","valid@example.test").param("phone","0900000012").param("city","Synthetic city").param("password","x"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("signupRequest","password")).andReturn();
            Assertions.assertTrue(invalid.getResponse().getContentAsString().contains("Synthetic city"));save("signup-error",lang,invalid);
            for(boolean success:List.of(true,false)) {
                when(operator.completeRecovery(12,"synthetic")).thenReturn(success);
                var result=mvc.perform(post("/account/recovery").with(csrf()).param("id","12").param("token","synthetic").cookie(new Cookie("redhope-language",lang)))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(header().string("Referrer-Policy","no-referrer")).andReturn();
                save(success?"recovery-success":"recovery-invalid",lang,result);
            }
            save("forgot-sent",lang,mvc.perform(post("/forgot-password").with(csrf()).param("email","absent@example.test").cookie(new Cookie("redhope-language",lang)))
                .andExpect(status().isOk()).andExpect(model().attribute("sent",true)).andReturn());
            save("password-invalid",lang,mvc.perform(post("/account/password").with(csrf()).param("id","12").param("token","synthetic").param("purpose","reset").param("password","synthetic-only").cookie(new Cookie("redhope-language",lang)))
                .andExpect(status().isOk()).andExpect(model().attribute("error",true)).andExpect(header().string("Cache-Control","no-store")).andReturn());
        }
        for(String route:List.of("/account/password","/account/recovery","/signup","/forgot-password"))mvc.perform(post(route)).andExpect(status().isForbidden());
        mvc.perform(get("/account/password")).andExpect(header().string("Referrer-Policy","no-referrer")).andExpect(header().string("Cache-Control","no-store"));
        for(String role:List.of("USER","HOSPITAL_ADMIN","SUPER_ADMIN")) {
            actor.setRole(Role.valueOf("ROLE_"+role));
            mvc.perform(get("/login").with(user(actor.getEmail()).roles(role))).andExpect(redirectedUrl(role.equals("USER")?"/user/dashboard":role.equals("HOSPITAL_ADMIN")?"/hospital/dashboard":"/admin/dashboard"));
        }
    }
    @Test void directoryNearbyExposesDirectCheckAndCorrectSuspendedStateWithoutLeakingNotes()throws Exception {
        when(directory.search(any(),any(),any(),any(),any())).thenReturn(List.of(facility("DIRECT_FACILITY",12L,null)));
        mvc.perform(post("/api/public/hospitals/nearby").with(csrf()).contentType("application/json").content("{\"latitude\":16.8,\"longitude\":96.1}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("PARTNER_SUSPENDED"))
            .andExpect(jsonPath("$[0].verificationMethod").value("DIRECT_FACILITY"))
            .andExpect(jsonPath("$[0].verifiedAt").exists()).andExpect(jsonPath("$[0].verificationNote").doesNotExist());
        mvc.perform(post("/api/public/hospitals/nearby").contentType("application/json").content("{\"latitude\":16.8,\"longitude\":96.1}")).andExpect(status().isForbidden());
    }
    @Test void inactiveUrgentLinksKeepContactAndRemoveDonationAction()throws Exception {
        for(String state:List.of("EXPIRED","CLOSED")) {
            var n=needs.active().getFirst();
            when(needs.publicNeed(12)).thenReturn(new UrgentNeedService.Need(n.id(),n.hospitalId(),n.hospitalName(),n.phone(),n.address(),n.bloodType(),n.quantity(),n.neededDate(),n.message(),n.scope(),n.region(),n.township(),24,state,n.publishedAt(),n.expiresAt(),null,1));
            String html=render("/urgent-needs/12","en",null,"urgent-"+state.toLowerCase());
            Assertions.assertTrue(html.contains("tel:0900000012"));
            Assertions.assertFalse(html.contains("href=\"/user/donate-blood\"><span data-i18n=\"legacy.74939b15acdb\""));
        }
    }
}
