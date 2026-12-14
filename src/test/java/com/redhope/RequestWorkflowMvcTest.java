package com.redhope;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.redhope.controller.RequestWorkflowController;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.UserRepository;
import com.redhope.service.*;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** MVC dispatch contract; session/CSRF enforcement is separately covered by security tests. */
class RequestWorkflowMvcTest {
    BloodRequestService requests = mock(BloodRequestService.class);
    InventoryService inventory = mock(InventoryService.class);
    UserRepository users = mock(UserRepository.class);
    User actor = new User(); BloodRequest request = new BloodRequest(); Hospital hospital = new Hospital();
    MockMvc mvc;
    @BeforeEach void setup() {
        actor.setId(2L); actor.setEmail("synthetic@example.test"); hospital.setId(1L);
        request.setId(4L); request.setHospital(hospital); request.setRequester(actor);
        when(users.findByEmail(actor.getEmail())).thenReturn(Optional.of(actor));
        when(requests.getVisibleRequest(4L, actor)).thenReturn(request);
        when(requests.getTimeline(4L, actor)).thenReturn(List.of());
        mvc = MockMvcBuilders.standaloneSetup(new RequestWorkflowController(requests, inventory, users, mock(RequestEvidenceService.class))).build();
    }
    @Test void userDetailAndEvidenceDispatchAndPrivateDenial() throws Exception {
        mvc.perform(get("/user/requests/4").principal(() -> actor.getEmail()))
                .andExpect(view().name("request/detail")).andExpect(model().attribute("hospitalAdmin", false));
        request.setSyntheticEvidence(true);
        mvc.perform(get("/user/requests/4/evidence").principal(() -> actor.getEmail()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("No patient information")));
        when(requests.getVisibleRequest(4L, actor)).thenThrow(new org.springframework.security.access.AccessDeniedException("private"));
        mvc.perform(get("/user/requests/4/evidence").principal(() -> actor.getEmail())).andExpect(status().isForbidden());
    }
    @Test void hospitalDecisionsRequireActorReasonAndRedirectToTimeline() throws Exception {
        actor.setRole(Role.ROLE_HOSPITAL_ADMIN); actor.setHospitalId(1L);
        for (String action : new String[]{"approve", "reject", "information", "complete", "cancel", "decline-cancellation"}) {
            mvc.perform(post("/hospital/requests/4/" + action).principal(() -> actor.getEmail())
                    .param("reason", "Synthetic review").param("evidenceRequired", "true"))
                    .andExpect(redirectedUrl("/hospital/requests/4"));
        }
        verify(requests).approveRequest(4L, hospital, actor, "Synthetic review");
        verify(requests).requestInformation(4L, hospital, actor, "Synthetic review", true);
        verify(requests).completeRequest(4L, hospital, actor, "Synthetic review");
        verify(requests).cancelRequest(4L, hospital, actor, "Synthetic review");
        verify(requests).declineCancellation(4L, hospital, actor, "Synthetic review");
    }
    @Test void informationAndCancellationResponsesUseAuthenticatedUser() throws Exception {
        mvc.perform(post("/user/requests/4/respond").principal(() -> actor.getEmail()).param("reason", "Synthetic answer").param("syntheticEvidence", "true"))
                .andExpect(redirectedUrl("/user/requests/4"));
        verify(requests).respond(4L, actor, "Synthetic answer", true);
        mvc.perform(post("/user/requests/4/cancel").principal(() -> actor.getEmail()).param("reason", "Synthetic cancel"))
                .andExpect(redirectedUrl("/user/requests/4"));
        verify(requests).requestCancellation(4L, actor, "Synthetic cancel");
        when(requests.requestCancellation(4L, actor, "Repeated")).thenThrow(new IllegalArgumentException("Already requested"));
        mvc.perform(post("/user/requests/4/cancel").principal(() -> actor.getEmail()).param("reason", "Repeated"))
                .andExpect(redirectedUrl("/user/requests/4")).andExpect(flash().attribute("errorMessage", "Already requested"));
    }
}
