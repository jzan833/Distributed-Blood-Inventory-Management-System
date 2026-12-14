package com.redhope;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import com.redhope.config.SecurityConfig;
import com.redhope.controller.RequestEvidenceController;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Actual session/CSRF/role filters and MVC controller, no network or database. */
@SpringJUnitWebConfig(RequestEvidenceSecurityTest.Config.class)
class RequestEvidenceSecurityTest {
    @Configuration @EnableWebMvc
    @Import({SecurityConfig.class, CustomAuthenticationSuccessHandler.class, CustomLogoutSuccessHandler.class, RequestEvidenceController.class})
    static class Config {
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean HospitalRepository hospitals() { return mock(HospitalRepository.class); }
        @Bean BloodRequestService requests() { return mock(BloodRequestService.class); }
        @Bean RequestEvidenceService evidence() { return mock(RequestEvidenceService.class); }
    }
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired RequestEvidenceService evidence;
    User account; MockMvc mvc;
    String path = "/user/requests/4/evidence";
    @BeforeEach void setup() {
        reset(users, hospitals, evidence);
        account = new User(); account.setId(1L); account.setEmail("synthetic@example.test");
        account.setPassword("synthetic-unusable-password-hash");
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").sessionAttr("REDHOPE_CREDENTIAL_VERSION", AuthenticatedAccount.fingerprint(account.getPassword()))).build();
    }
    MockMultipartFile fixture() { return new MockMultipartFile("file", RequestEvidenceService.FILE_NAME, "text/plain", RequestEvidenceService.fixtureBytes()); }
    @Test void uploadAndDeletionRequireValidCsrf() throws Exception {
        mvc.perform(multipart(path + "/upload").file(fixture()).with(user(account.getEmail()).roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(multipart(path + "/upload").file(fixture()).with(user(account.getEmail()).roles("USER")).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(post(path + "/delete").with(user(account.getEmail()).roles("USER"))).andExpect(status().isForbidden());
        verifyNoInteractions(evidence);
        mvc.perform(multipart(path + "/upload").file(fixture()).with(user(account.getEmail()).roles("USER")).with(csrf())).andExpect(redirectedUrl("/user/requests/4"));
        verify(evidence).upload(eq(4L), same(account), any());
        mvc.perform(post(path + "/delete").with(user(account.getEmail()).roles("USER")).with(csrf())).andExpect(redirectedUrl("/user/requests/4"));
        verify(evidence).deleteSynthetic(4L, account);
    }
    @Test void unauthenticatedAndSuperAdminCannotReadFilesOrUseUpload() throws Exception {
        mvc.perform(get(path + "/file")).andExpect(status().is3xxRedirection());
        account.setRole(Role.ROLE_SUPER_ADMIN);
        for (String route : new String[]{path + "/file", "/hospital/requests/4/evidence/file"})
            mvc.perform(get(route).with(user(account.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/requests/4/evidence/file").with(user(account.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isNotFound());
        mvc.perform(multipart(path + "/upload").file(fixture()).with(user(account.getEmail()).roles("SUPER_ADMIN")).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(evidence);
    }
    @Test void attachmentUsesSafeHeadersAndPrivateDenialHasNoBytes() throws Exception {
        when(evidence.download(4L, account)).thenReturn(RequestEvidenceService.fixtureBytes());
        mvc.perform(get(path + "/file").with(user(account.getEmail()).roles("USER")))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=synthetic-evidence.txt"))
                .andExpect(content().bytes(RequestEvidenceService.fixtureBytes()));
        when(evidence.download(4L, account)).thenThrow(new org.springframework.security.access.AccessDeniedException("private"));
        mvc.perform(get(path + "/file").with(user(account.getEmail()).roles("USER")))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", "no-store")).andExpect(content().string(""));
    }
    @Test void suspendedHospitalRetainsReadOnlyCaseFileAccess() throws Exception {
        account.setRole(Role.ROLE_HOSPITAL_ADMIN); account.setHospitalId(3L);
        Hospital hospital = new Hospital(); hospital.setId(3L); hospital.setStatus(HospitalStatus.SUSPENDED);
        when(hospitals.findById(3L)).thenReturn(Optional.of(hospital));
        when(evidence.download(4L, account)).thenReturn(RequestEvidenceService.fixtureBytes());
        mvc.perform(get("/hospital/requests/4/evidence/file").with(user(account.getEmail()).roles("HOSPITAL_ADMIN"))).andExpect(status().isOk());
        mvc.perform(multipart(path + "/upload").file(fixture()).with(user(account.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf())).andExpect(status().isForbidden());
        verify(evidence, never()).upload(any(), any(), any());
    }
    @Test void validationErrorsRedirectWithoutEchoingFileBytes() throws Exception {
        doThrow(new IllegalArgumentException("Only synthetic files accepted.")).when(evidence).upload(any(), any(), any());
        mvc.perform(multipart(path + "/upload").file(fixture()).with(user(account.getEmail()).roles("USER")).with(csrf()))
                .andExpect(redirectedUrl("/user/requests/4")).andExpect(flash().attribute("errorMessage", "Only synthetic files accepted."));
    }
}
