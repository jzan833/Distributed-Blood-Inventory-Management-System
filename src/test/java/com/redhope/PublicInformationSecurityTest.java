package com.redhope;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.redhope.config.SecurityConfig;
import com.redhope.controller.PublicInformationController;
import com.redhope.entity.User;
import com.redhope.enums.*;
import com.redhope.handler.*;
import com.redhope.repository.*;
import com.redhope.service.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Anonymous discovery and state-changing CSRF checks use the real session/role security filters. */
@SpringJUnitWebConfig(PublicInformationSecurityTest.Config.class)
class PublicInformationSecurityTest {
    @Configuration @EnableWebMvc
    @Import({SecurityConfig.class,CustomAuthenticationSuccessHandler.class,CustomLogoutSuccessHandler.class,PublicInformationController.class})
    static class Config {
        @Bean UserRepository users(){return mock(UserRepository.class);}
        @Bean HospitalRepository hospitals(){return mock(HospitalRepository.class);}
        @Bean PublicDirectoryService directory(){return mock(PublicDirectoryService.class);}
        @Bean PublicInformationService information(){return mock(PublicInformationService.class);}
        @Bean jakarta.persistence.EntityManagerFactory entityManagerFactory(){var factory=mock(jakarta.persistence.EntityManagerFactory.class);when(factory.createEntityManager()).thenReturn(mock(jakarta.persistence.EntityManager.class));return factory;}
    }
    @Autowired WebApplicationContext context;@Autowired UserRepository users;@Autowired HospitalRepository hospitals;
    @Autowired PublicDirectoryService directory;@Autowired PublicInformationService content;MockMvc mvc;User actor;
    @BeforeEach void setup(){reset(users,hospitals,directory,content);actor=new User();actor.setId(1L);actor.setEmail("admin@example.test");actor.setPassword("synthetic-hash");actor.setRole(Role.ROLE_SUPER_ADMIN);actor.setStatus(UserStatus.ACTIVE);when(users.findByEmail(actor.getEmail())).thenReturn(Optional.of(actor));
        when(directory.search(any(),any(),any(),any(),any())).thenReturn(List.of());when(content.published(any(),any())).thenReturn(List.of());
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).defaultRequest(get("/").sessionAttr("REDHOPE_CREDENTIAL_VERSION",AuthenticatedAccount.fingerprint(actor.getPassword()))).build();}
    @Test void publicDirectoryHealthPolicyAndAnnouncementPagesAreAnonymous()throws Exception{
        for(String path:List.of("/hospitals","/directory-policy","/health-information","/announcements"))mvc.perform(get(path)).andExpect(status().isOk());
        mvc.perform(get("/user/request-blood")).andExpect(status().is3xxRedirection());mvc.perform(get("/user/donate-blood")).andExpect(status().is3xxRedirection());
    }
    @Test void browserNearbyLocationPostIsPublicButStillRequiresCsrf()throws Exception{
        mvc.perform(post("/api/public/hospitals/nearby").contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":16.8,\"longitude\":96.1}")).andExpect(status().isForbidden());
        when(directory.search(eq(null),eq(null),eq(null),eq(16.8),eq(96.1))).thenReturn(List.of());
        mvc.perform(post("/api/public/hospitals/nearby").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":16.8,\"longitude\":96.1}")).andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(post("/api/public/hospitals/nearby").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":91,\"longitude\":96.1}")).andExpect(status().isBadRequest());
    }
    @Test void publicContentEditingRequiresSuperAdminAndCsrf()throws Exception{
        mvc.perform(get("/admin/directory")).andExpect(status().is3xxRedirection());mvc.perform(get("/admin/public-content")).andExpect(status().is3xxRedirection());
        actor.setRole(Role.ROLE_USER);
        mvc.perform(get("/admin/public-content").with(user(actor.getEmail()).roles("USER"))).andExpect(status().isForbidden());
        actor.setRole(Role.ROLE_HOSPITAL_ADMIN);
        mvc.perform(post("/admin/public-content").with(user(actor.getEmail()).roles("HOSPITAL_ADMIN")).with(csrf())).andExpect(status().isForbidden());
        actor.setRole(Role.ROLE_SUPER_ADMIN);
        mvc.perform(post("/admin/public-content/3/archive").with(user(actor.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/public-content").with(user(actor.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/admin/directory").with(user(actor.getEmail()).roles("SUPER_ADMIN"))).andExpect(status().isOk());
    }
}
