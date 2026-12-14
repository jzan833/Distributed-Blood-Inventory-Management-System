package com.redhope;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.redhope.config.SecurityConfig;
import com.redhope.controller.PublicInformationController;
import com.redhope.controller.UrgentNeedController;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.enums.Role;
import com.redhope.handler.*;
import com.redhope.repository.*;
import com.redhope.service.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Actual security filters and controller; no database/SMTP or production configuration. */
@SpringJUnitWebConfig(UrgentNeedSecurityTest.Config.class)
class UrgentNeedSecurityTest {
    @Configuration @EnableWebMvc
    @Import({SecurityConfig.class,CustomAuthenticationSuccessHandler.class,CustomLogoutSuccessHandler.class,UrgentNeedController.class,PublicInformationController.class})
    static class Config {
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean HospitalRepository hospitals() { return mock(HospitalRepository.class); }
        @Bean UrgentNeedService needs() { return mock(UrgentNeedService.class); }
        @Bean LocationService locations() { return mock(LocationService.class); }
        @Bean PublicDirectoryService directory() { return mock(PublicDirectoryService.class); }
        @Bean PublicInformationService information() { return mock(PublicInformationService.class); }
        @Bean jakarta.persistence.EntityManagerFactory entityManagerFactory() {
            var factory=mock(jakarta.persistence.EntityManagerFactory.class);
            when(factory.createEntityManager()).thenReturn(mock(jakarta.persistence.EntityManager.class));return factory;
        }
    }
    @Autowired WebApplicationContext context;
    @Autowired PublicDirectoryService directory;
    @Autowired PublicInformationService information;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired UrgentNeedService needs;
    @Autowired LocationService locations;
    MockMvc mvc; User account;Hospital hospital;
    @BeforeEach void setup() {
        reset(users,hospitals,needs,locations);
        reset(directory,information);
        when(directory.search(any(),any(),any(),any(),any())).thenReturn(List.of());
        when(information.published(any(),any())).thenReturn(List.of());
        account=new User();account.setId(1L);account.setEmail("synthetic@example.test");account.setPassword("synthetic-hash");account.setRole(Role.ROLE_HOSPITAL_ADMIN);account.setHospitalId(3L);
        hospital=new Hospital();hospital.setId(3L);
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));when(hospitals.findById(3L)).thenReturn(Optional.of(hospital));
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).defaultRequest(get("/").sessionAttr("REDHOPE_CREDENTIAL_VERSION",AuthenticatedAccount.fingerprint(account.getPassword()))).build();
        var now=LocalDateTime.of(2030,1,1,12,0);when(needs.now()).thenReturn(now);
        when(needs.publicNeed(7)).thenReturn(new UrgentNeedService.Need(7,3,"Synthetic hospital","5550100","Synthetic address",BloodType.O_POSITIVE,1,now.toLocalDate(),"Public message","REGION","Region A",null,24,"PUBLISHED",now,now.plusDays(1),now,1));
    }
    @Test void anonymousPublicReadAndSignInBoundary() throws Exception {
        mvc.perform(get("/urgent-needs")).andExpect(status().isOk());mvc.perform(get("/urgent-needs/7")).andExpect(status().isOk());mvc.perform(get("/hospitals")).andExpect(status().isOk());
        mvc.perform(get("/hospital/urgent-needs")).andExpect(status().is3xxRedirection());mvc.perform(get("/user/alert-profile")).andExpect(status().is3xxRedirection());
    }
    @Test void lifecyclePostsRequireCsrfAndAuthenticatedHospitalActor() throws Exception {
        for(String action:List.of("publish","resend","close")) {
            String path="/hospital/urgent-needs/7/"+action;
            account.setRole(Role.ROLE_HOSPITAL_ADMIN);
        mvc.perform(post(path).with(user(account.getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isForbidden());
            mvc.perform(post(path).with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
            mvc.perform(post(path).with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf()).param("hospitalId","999")).andExpect(redirectedUrl("/hospital/urgent-needs"));
        }
        verify(needs).publish(7,account);verify(needs).resend(7,account);verify(needs).close(7,account);
    }
    @Test void donorAndSuperAdminCannotPublishAndHospitalCannotEditLocation() throws Exception {
        for(Role role:List.of(Role.ROLE_USER,Role.ROLE_SUPER_ADMIN)) {
            account.setRole(role);mvc.perform(post("/hospital/urgent-needs/7/publish").with(user(account.getEmail()).authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority(role.name()))).with(csrf())).andExpect(status().isForbidden());
        }
        account.setRole(Role.ROLE_HOSPITAL_ADMIN);
        mvc.perform(post("/admin/hospitals/3/location").with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf()).param("region","Region A").param("township","Township A")).andExpect(status().isForbidden());
        verifyNoInteractions(locations);verify(needs,never()).publish(anyLong(),any());
    }
    @Test void suspendedHospitalAndCrossHospitalServiceDenialsAreEnforced() throws Exception {
        hospital.setStatus(HospitalStatus.SUSPENDED);
        mvc.perform(post("/hospital/urgent-needs/7/publish").with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf())).andExpect(status().isForbidden());
        verify(needs,never()).publish(anyLong(),any());hospital.setStatus(HospitalStatus.ACTIVE);
        doThrow(new org.springframework.security.access.AccessDeniedException("Other hospital")).when(needs).publish(7,account);
        mvc.perform(post("/hospital/urgent-needs/7/publish").with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf())).andExpect(status().isForbidden());
    }
    @Test void savedHospitalsUseSignedInOwner() throws Exception {
        account.setRole(Role.ROLE_USER);
        String path="/user/saved-hospitals/7";
        mvc.perform(post(path).with(user(account.getEmail()).roles("USER")).param("save","true"))
                .andExpect(status().isForbidden());
        account.setRole(Role.ROLE_HOSPITAL_ADMIN);
        mvc.perform(post(path).with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf()).param("save","true"))
                .andExpect(status().isForbidden());
        account.setRole(Role.ROLE_USER);
        account.setRole(Role.ROLE_USER);
        for(boolean save : new boolean[]{true,false}) {
            mvc.perform(post(path).with(user(account.getEmail()).roles("USER")).with(csrf())
                    .param("userId","999").param("save",String.valueOf(save)))
                    .andExpect(redirectedUrl("/user/dashboard#saved-hospitals"));
            verify(locations).saveFacility(account,7L,save);
        }
    }

    @Test void draftAndOwnProfileRequireCsrfAndDoNotTrustSubmittedIdentity() throws Exception {
        mvc.perform(post("/hospital/urgent-needs").with(user(account.getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isForbidden());
        when(needs.draft(any(),eq(account))).thenReturn(7L);
        mvc.perform(post("/hospital/urgent-needs").with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf()).param("bloodType","O_POSITIVE").param("quantity","2").param("neededDate","2030-01-01").param("message","Public message").param("hospitalId","999")).andExpect(redirectedUrl("/hospital/urgent-needs/7/review"));
        account.setRole(Role.ROLE_USER);
        mvc.perform(post("/user/alert-profile").with(user(account.getEmail()).roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(post("/user/alert-profile").with(user(account.getEmail()).roles("USER")).with(csrf()).param("userId","999").param("bloodType","O_POSITIVE").param("region","Region A").param("township","Township A")).andExpect(redirectedUrl("/user/alert-profile"));
        verify(locations).profile(account,"O_POSITIVE","Region A","Township A",null,null,null);
    }
}
