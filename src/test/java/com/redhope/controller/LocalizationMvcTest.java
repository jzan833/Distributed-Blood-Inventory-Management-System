package com.redhope.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.redhope.config.LocaleConfig;
import com.redhope.config.SecurityConfig;
import com.redhope.dto.EligibilityDTO;
import com.redhope.dto.StepperStatusDTO;
import com.redhope.dto.RecentActivityDTO;
import com.redhope.dto.UrgentNeedDTO;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.enums.RequestStatus;
import com.redhope.enums.Urgency;
import com.redhope.handler.CustomAuthenticationSuccessHandler;
import com.redhope.handler.CustomLogoutSuccessHandler;
import com.redhope.repository.UserRepository;
import com.redhope.service.AuthService;
import com.redhope.service.BloodRequestService;
import com.redhope.service.DashboardService;
import com.redhope.service.DonationService;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest({PublicController.class, UserController.class})
@Import({LocaleConfig.class, SecurityConfig.class,
        CustomAuthenticationSuccessHandler.class, CustomLogoutSuccessHandler.class})
class LocalizationMvcTest {

    @Autowired
    private MockMvc mvc;

    @MockBean private AuthService authService;
    @MockBean private UserRepository userRepository;
    @MockBean private DashboardService dashboardService;
    @MockBean private BloodRequestService bloodRequestService;
    @MockBean private DonationService donationService;

    @Test
    void firstVisitDefaultsToMyanmar() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<html lang=\"my\"")))
                .andExpect(content().string(containsString("သွေးတစ်စက်ချင်းစီဖြင့်")))
                .andExpect(content().string(containsString("?lang=en")))
                .andExpect(content().string(containsString("href=\"#main\"")))
                .andExpect(content().string(containsString("href=\"/signup\"")))
                .andExpect(content().string(not(containsString("href=\"#\""))));
    }

    @Test
    void languageChoicePersistsInCookieAndAppliesToLogin() throws Exception {
        mvc.perform(get("/").param("lang", "en"))
                .andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", containsString("redhope_lang=en")))
                .andExpect(header().string("Set-Cookie", containsString("Max-Age=31536000")))
                .andExpect(content().string(containsString("<html lang=\"en\"")))
                .andExpect(content().string(containsString("With every drop of blood,")));

        mvc.perform(get("/login").cookie(new Cookie("redhope_lang", "en")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<html lang=\"en\"")))
                .andExpect(content().string(containsString("Welcome back")))
                .andExpect(content().string(containsString("Forgot password?")));
    }

    @Test
    void unsupportedLanguageDoesNotReplaceDefault() throws Exception {
        mvc.perform(get("/").param("lang", "fr"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<html lang=\"my\"")))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void unsupportedCookieLanguageIsResetToMyanmar() throws Exception {
        mvc.perform(get("/").cookie(new Cookie("redhope_lang", "fr")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<html lang=\"my\"")))
                .andExpect(header().string("Set-Cookie", containsString("redhope_lang=my")));
    }

    @Test
    @WithMockUser(username = "viewer@example.test", roles = "USER")
    void signedInDashboardUsesSavedLanguageWithoutChangingRole() throws Exception {
        prepareDashboard();

        mvc.perform(get("/user/dashboard").cookie(new Cookie("redhope_lang", "en")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<html lang=\"en\"")))
                .andExpect(content().string(containsString("Welcome back, Test User")))
                .andExpect(content().string(containsString("No requests or donations found.")))
                .andExpect(content().string(not(containsString("unused service copy"))));
    }

    @Test
    @WithMockUser(username = "viewer@example.test", roles = "USER")
    void dashboardLocalizesDynamicStatusAndEscapesHospitalName() throws Exception {
        User user = prepareDashboard();
        String untrustedHospitalName = "<script>alert(1)</script>";
        when(dashboardService.getUrgentNeeds(user)).thenReturn(List.of(new UrgentNeedDTO(
                1L, untrustedHospitalName, BloodType.O_POSITIVE, Urgency.CRITICAL,
                LocalDateTime.of(2026, 12, 7, 12, 0))));
        when(dashboardService.getRecentActivity(user)).thenReturn(List.of(new RecentActivityDTO(
                "request", 1L, untrustedHospitalName, BloodType.O_POSITIVE,
                RequestStatus.APPROVED, Urgency.HIGH, LocalDateTime.of(2026, 12, 7, 12, 0))));
        when(dashboardService.getStatusStepperData(user))
                .thenReturn(new StepperStatusDTO(2, "APPROVED", true, "unused service copy"));

        mvc.perform(get("/user/dashboard").cookie(new Cookie("redhope_lang", "en")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Critical")))
                .andExpect(content().string(containsString("High")))
                .andExpect(content().string(containsString("Approved")))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")))
                .andExpect(content().string(not(containsString(untrustedHospitalName))));
    }

    @Test
    void rendersSixLocalVisualPreviewPages() throws Exception {
        Path preview = Path.of("target", "preview");
        Files.createDirectories(preview);
        prepareDashboard();

        for (String language : List.of("my", "en")) {
            savePreview(preview, "landing", language,
                    mvc.perform(get("/").param("lang", language)).andExpect(status().isOk()).andReturn());
            savePreview(preview, "login", language,
                    mvc.perform(get("/login").param("lang", language)).andExpect(status().isOk()).andReturn());
            savePreview(preview, "dashboard", language,
                    mvc.perform(get("/user/dashboard").param("lang", language)
                            .with(user("viewer@example.test").roles("USER")))
                            .andExpect(status().isOk()).andReturn());
        }

        try (var files = Files.walk(Path.of("src", "main", "resources", "static"))) {
            files.filter(Files::isRegularFile).forEach(source -> {
                try {
                    Path target = preview.resolve(Path.of("src", "main", "resources", "static").relativize(source));
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                } catch (Exception e) {
                    throw new IllegalStateException("Cannot copy preview asset", e);
                }
            });
        }

        Files.writeString(preview.resolve("index.html"), """
                <!doctype html><html lang="en"><meta charset="utf-8"><title>RedHope V2 local preview</title>
                <style>body{font:1.1rem system-ui;max-width:700px;margin:3rem auto;padding:1rem}a{display:block;padding:.6rem}small{color:#555}</style>
                <h1>RedHope V2 local visual preview</h1>
                <p>Rendered with sample data. Forms and database actions are disabled in this preview.</p>
                <h2>Myanmar</h2><a href="landing-my.html">Landing</a><a href="login-my.html">Login</a><a href="dashboard-my.html">User dashboard</a>
                <h2>English</h2><a href="landing-en.html">Landing</a><a href="login-en.html">Login</a><a href="dashboard-en.html">User dashboard</a>
                <small>The actual app still requires a local database for interactive testing.</small>
                </html>
                """, StandardCharsets.UTF_8);
    }

    private User prepareDashboard() {
        User user = new User();
        user.setFullName("Test User");
        user.setBloodType(BloodType.O_POSITIVE);
        when(userRepository.findByEmail("viewer@example.test")).thenReturn(Optional.of(user));
        when(dashboardService.getEligibility(user)).thenReturn(new EligibilityDTO(user));
        when(dashboardService.getUrgentNeeds(user)).thenReturn(List.of());
        when(dashboardService.getRecentActivity(user)).thenReturn(List.of());
        when(dashboardService.getStatusStepperData(user))
                .thenReturn(new StepperStatusDTO(0, "NONE", false, "unused service copy"));
        return user;
    }

    private void savePreview(Path preview, String page, String language, MvcResult result) throws Exception {
        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String route = switch (page) {
            case "landing" -> "/";
            case "login" -> "/login";
            default -> "/user/dashboard";
        };
        for (String option : List.of("my", "en")) {
            html = html.replace("href=\"" + route + "?lang=" + option + "\"",
                    "href=\"" + page + "-" + option + ".html\"");
        }
        Files.writeString(preview.resolve(page + "-" + language + ".html"), html, StandardCharsets.UTF_8);
    }
}
