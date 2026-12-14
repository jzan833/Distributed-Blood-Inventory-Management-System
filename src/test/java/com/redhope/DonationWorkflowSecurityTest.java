package com.redhope;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import com.redhope.config.SecurityConfig;
import com.redhope.controller.DonationWorkflowController;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.enums.Role;
import com.redhope.handler.*;
import com.redhope.repository.*;
import com.redhope.service.*;
import java.util.Optional;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Actual session/CSRF/role filters and MVC controller, no network or database. */
@SpringJUnitWebConfig(DonationWorkflowSecurityTest.Config.class)
class DonationWorkflowSecurityTest {
    @Configuration @EnableWebMvc
    @Import({SecurityConfig.class, CustomAuthenticationSuccessHandler.class, CustomLogoutSuccessHandler.class, DonationWorkflowController.class})
    static class Config {
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean HospitalRepository hospitals() { return mock(HospitalRepository.class); }
        @Bean DonationService donations() { return mock(DonationService.class); }
        @Bean jakarta.persistence.EntityManagerFactory entityManagerFactory() {
            var factory = mock(jakarta.persistence.EntityManagerFactory.class);
            when(factory.createEntityManager()).thenReturn(mock(jakarta.persistence.EntityManager.class));
            return factory;
        }
    }
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired DonationService donations;
    User account; BloodDonation donation; MockMvc mvc;
    String path = "/user/donations/4";
    @BeforeEach void setup() {
        reset(users, hospitals, donations);
        account = new User(); account.setId(1L); account.setEmail("synthetic@example.test"); account.setPassword("synthetic-unusable-hash");
        Hospital hospital = new Hospital(); hospital.setId(3L); donation = new BloodDonation(); donation.setHospital(hospital);
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
        when(donations.getVisibleDonation(4L, account)).thenReturn(donation);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").sessionAttr("REDHOPE_CREDENTIAL_VERSION", AuthenticatedAccount.fingerprint(account.getPassword()))).build();
    }
    @Test void donorWritesRequireCsrfAndUseAuthenticatedActor() throws Exception {
        for (String action : new String[]{"respond","reschedule","accept","decline","cancel"}) {
            mvc.perform(post(path + "/" + action).with(user(account.getEmail()).roles("USER")).param("reason", "Synthetic reason"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(path + "/" + action).with(user(account.getEmail()).roles("USER")).with(csrf().useInvalidToken()).param("reason", "Synthetic reason"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(path + "/" + action).with(user(account.getEmail()).roles("USER")).with(csrf()).param("reason", "Synthetic reason")
                    .param("date", "2030-01-02").param("time", "10:00"))
                    .andExpect(redirectedUrl(path));
        }
        verify(donations).cancelByDonor(4L, account, "Synthetic reason");
        verify(donations).reschedule(4L, account, java.time.LocalDate.of(2030,1,2), java.time.LocalTime.of(10,0), "Synthetic reason");
    }
    @Test void hospitalActionsDispatchReasonTypeAndCheckWithoutTrustingClientHospital() throws Exception {
        account.setRole(Role.ROLE_HOSPITAL_ADMIN); account.setHospitalId(3L);
        when(hospitals.findById(3L)).thenReturn(Optional.of(donation.getHospital()));
        for (String action : new String[]{"approve","reject","information","alternative","complete","check","cancel"}) {
            mvc.perform(post("/hospital/donations/4/" + action).with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf())
                    .param("reason", "Synthetic reason").param("date", "2030-01-02").param("time", "10:00")
                    .param("bloodType", "A_POSITIVE").param("usable", "true").param("hospitalId", "999"))
                    .andExpect(redirectedUrl("/hospital/donations/4"));
        }
        verify(donations).completeDonation(4L, donation.getHospital(), account, com.redhope.enums.BloodType.A_POSITIVE, "Synthetic reason");
        verify(donations).checkDonation(4L, donation.getHospital(), account, true, "Synthetic reason");
    }
    @Test void unauthenticatedAndSuperAdminDeniedAndSuspendedHospitalReadOnly() throws Exception {
        mvc.perform(get(path)).andExpect(status().is3xxRedirection());
        account.setRole(Role.ROLE_SUPER_ADMIN);
        mvc.perform(get(path).with(user(account.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get("/hospital/donations/4").with(user(account.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isForbidden());
        account.setRole(Role.ROLE_HOSPITAL_ADMIN); account.setHospitalId(3L);
        donation.getHospital().setStatus(HospitalStatus.SUSPENDED);
        when(hospitals.findById(3L)).thenReturn(Optional.of(donation.getHospital()));
        mvc.perform(get("/hospital/donations/4").with(user(account.getEmail()).roles("HOSPITAL_ADMIN")))
                .andExpect(status().isOk()).andExpect(view().name("donation/detail"));
        mvc.perform(post("/hospital/donations/4/approve").with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf()).param("reason", "Blocked"))
                .andExpect(status().isForbidden());
        verify(donations, never()).approveDonation(any(), any(), any(), any());
    }
    @Test void serviceDenialAndMissingReasonCannotBeBypassed() throws Exception {
        when(donations.getVisibleDonation(4L, account)).thenThrow(new org.springframework.security.access.AccessDeniedException("private"));
        mvc.perform(get(path).with(user(account.getEmail()).roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(post(path + "/cancel").with(user(account.getEmail()).roles("USER")).with(csrf())).andExpect(status().isBadRequest());
        verify(donations, never()).cancelByDonor(any(), any(), any());
    }
}
