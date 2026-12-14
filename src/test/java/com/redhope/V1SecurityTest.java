package com.redhope;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Optional;

import com.redhope.config.SecurityConfig;
import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.handler.CustomAuthenticationSuccessHandler;
import com.redhope.handler.CustomLogoutSuccessHandler;
import com.redhope.repository.UserRepository;
import com.redhope.repository.HospitalRepository;
import com.redhope.entity.Hospital;
import com.redhope.enums.HospitalStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

@SpringJUnitWebConfig(V1SecurityTest.Config.class)
class V1SecurityTest {
    @Configuration @EnableWebMvc
    @Import({SecurityConfig.class, CustomAuthenticationSuccessHandler.class, CustomLogoutSuccessHandler.class, Endpoints.class})
    static class Config {
        @Bean UserRepository userRepository() { return mock(UserRepository.class); }
        @Bean HospitalRepository hospitalRepository() { return mock(HospitalRepository.class); }
    }
    @RestController static class Endpoints {
        @GetMapping({"/user/test", "/hospital/test", "/admin/test", "/hospital/requests", "/hospital/donations"}) String test() { return "ok"; }
        @PostMapping({"/api/user/test", "/api/hospital/test", "/api/public/test", "/hospital/requests/1/approve", "/forgot-password", "/account/password", "/account/recovery"}) String postTest() { return "ok"; }
    }
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired HospitalRepository hospitals;
    @Autowired PasswordEncoder encoder;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(users, hospitals);
        Hospital active = new Hospital(); active.setId(1L);
        when(hospitals.findById(1L)).thenReturn(Optional.of(active));
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test void signInUsesPasswordAndRedirectsByRole() throws Exception {
        for (Role role : Role.values()) {
            User account = new User(); account.setEmail("synthetic@example.test");
            account.setPassword(encoder.encode("synthetic-password")); account.setRole(role);
            when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
            String path = role == Role.ROLE_USER ? "/user/dashboard" : role == Role.ROLE_HOSPITAL_ADMIN ? "/hospital/dashboard" : "/admin/dashboard";
            mvc.perform(post("/login").with(csrf()).param("email", account.getEmail()).param("password", "synthetic-password"))
                    .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(path));
            mvc.perform(post("/login").with(csrf()).param("email", account.getEmail()).param("password", "wrong"))
                    .andExpect(redirectedUrl("/login?error"));
        }
    }

    @Test void bannedAccountCannotSignIn() throws Exception {
        User account = new User(); account.setEmail("banned@example.test");
        account.setPassword(encoder.encode("synthetic-password")); account.setStatus(UserStatus.BANNED);
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
        mvc.perform(post("/login").with(csrf()).param("email", account.getEmail()).param("password", "synthetic-password"))
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test void routesRequireTheirOwnRole() throws Exception {
        mvc.perform(get("/user/test")).andExpect(status().is3xxRedirection());
        for (String role : new String[]{"USER", "HOSPITAL_ADMIN", "SUPER_ADMIN"}) {
            User account = new User(); account.setRole(Role.valueOf("ROLE_" + role)); account.setHospitalId(1L);
            account.setPassword("synthetic-hash");
            when(users.findByEmail("synthetic")).thenReturn(Optional.of(account));
            for (String path : new String[]{"user", "hospital", "admin"}) {
                boolean allowed = (role.equals("USER") && path.equals("user")) ||
                        (role.equals("HOSPITAL_ADMIN") && path.equals("hospital")) ||
                        (role.equals("SUPER_ADMIN") && path.equals("admin"));
                mvc.perform(get("/" + path + "/test").with(user("synthetic").roles(role)).sessionAttr("REDHOPE_CREDENTIAL_VERSION", com.redhope.service.AuthenticatedAccount.fingerprint(account.getPassword())))
                        .andExpect(status().is(allowed ? 200 : 403));
            }
        }
    }

    @Test void sessionApiWritesRequireCsrfToken() throws Exception {
        for (String path : new String[]{"/api/user/test", "/api/hospital/test", "/api/public/test"}) {
            String role = path.contains("hospital") ? "HOSPITAL_ADMIN" : "USER";
            User account = new User(); account.setRole(Role.valueOf("ROLE_" + role)); account.setHospitalId(1L);
            account.setPassword("synthetic-hash");
            when(users.findByEmail("synthetic")).thenReturn(Optional.of(account));
            mvc.perform(post(path).with(user("synthetic").roles(role))).andExpect(status().isForbidden());
            mvc.perform(post(path).with(user("synthetic").roles(role)).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
            mvc.perform(post(path).with(user("synthetic").roles(role)).with(csrf()).sessionAttr("REDHOPE_CREDENTIAL_VERSION", com.redhope.service.AuthenticatedAccount.fingerprint(account.getPassword()))).andExpect(status().isOk());
        }
    }

    @Test void publicAccountFormsRequireCsrf() throws Exception {
        for (String path : new String[]{"/forgot-password", "/account/password", "/account/recovery"}) {
            mvc.perform(post(path)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf())).andExpect(status().isOk());
        }
    }

    @Test void banInvalidatesAnExistingLoginSession() throws Exception {
        User account = new User(); account.setEmail("session@example.test");
        account.setPassword(encoder.encode("synthetic-password"));
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
        var login = mvc.perform(post("/login").with(csrf()).param("email", account.getEmail())
                .param("password", "synthetic-password")).andExpect(redirectedUrl("/user/dashboard")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(get("/user/test").session(session)).andExpect(status().isOk());
        account.setStatus(UserStatus.BANNED);
        mvc.perform(get("/user/test").session(session)).andExpect(status().isUnauthorized());
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
    }

    @Test void passwordChangeInvalidatesAnExistingLoginSession() throws Exception {
        User account = new User(); account.setEmail("reset-session@example.test");
        account.setPassword(encoder.encode("synthetic-password"));
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
        var login = mvc.perform(post("/login").with(csrf()).param("email", account.getEmail())
                .param("password", "synthetic-password")).andExpect(redirectedUrl("/user/dashboard")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(get("/user/test").session(session)).andExpect(status().isOk());
        account.setPassword(encoder.encode("new-synthetic-password"));
        mvc.perform(get("/user/test").session(session)).andExpect(status().isUnauthorized());
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
    }

    @Test void sessionWithoutCredentialVersionIsInvalidated() throws Exception {
        User account = new User(); account.setEmail("legacy@example.test");
        account.setPassword(encoder.encode("synthetic-password"));
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
        var login = mvc.perform(post("/login").with(csrf()).param("email", account.getEmail())
                .param("password", "synthetic-password")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        session.removeAttribute("REDHOPE_CREDENTIAL_VERSION");
        mvc.perform(get("/user/test").session(session)).andExpect(status().isUnauthorized());
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
    }

    @Test void suspendedHospitalSessionCanOnlyViewCases() throws Exception {
        User account = new User(); account.setEmail("hospital@example.test");
        account.setPassword(encoder.encode("synthetic-password"));
        account.setRole(Role.ROLE_HOSPITAL_ADMIN); account.setHospitalId(1L);
        when(users.findByEmail(account.getEmail())).thenReturn(Optional.of(account));
        Hospital hospital = new Hospital(); hospital.setId(1L);
        when(hospitals.findById(1L)).thenReturn(Optional.of(hospital));
        var login = mvc.perform(post("/login").with(csrf()).param("email", account.getEmail())
                .param("password", "synthetic-password")).andExpect(redirectedUrl("/hospital/dashboard")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(get("/hospital/test").session(session)).andExpect(status().isOk());
        hospital.setStatus(HospitalStatus.SUSPENDED);
        mvc.perform(get("/hospital/requests").session(session)).andExpect(status().isOk());
        mvc.perform(get("/hospital/donations").session(session)).andExpect(status().isOk());
        mvc.perform(get("/hospital/dashboard").session(session)).andExpect(redirectedUrl("/hospital/requests"));
        mvc.perform(get("/hospital/test").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/hospital/requests/1/approve").session(session).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/hospital/test").session(session).with(csrf())).andExpect(status().isForbidden());
        hospital.setStatus(HospitalStatus.ACTIVE);
        mvc.perform(get("/hospital/test").session(session)).andExpect(status().isOk());
    }
}
