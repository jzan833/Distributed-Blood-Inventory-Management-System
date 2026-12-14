package com.redhope;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.redhope.controller.HospitalController;
import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import com.redhope.service.*;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** MVC response contract only; the role/CSRF chain is tested separately. No services connect. */
class InventoryControllerTest {
    BloodRequestService requests = mock(BloodRequestService.class);
    BloodDonationRepository donations = mock(BloodDonationRepository.class);
    InventoryService inventory = mock(InventoryService.class);
    UserRepository users = mock(UserRepository.class);
    HospitalRepository hospitals = mock(HospitalRepository.class);
    MockMvc mvc;
    User admin = new User();
    Hospital hospital = new Hospital();

    @BeforeEach void setup() {
        admin.setEmail("synthetic-inventory@example.test");
        admin.setRole(Role.ROLE_HOSPITAL_ADMIN); admin.setHospitalId(1L);
        hospital.setId(1L);
        when(users.findByEmail(admin.getEmail())).thenReturn(Optional.of(admin));
        when(hospitals.findById(1L)).thenReturn(Optional.of(hospital));
        mvc = MockMvcBuilders.standaloneSetup(new HospitalController(users, hospitals,
                mock(com.redhope.service.OperationsService.class), inventory, requests, donations, mock(DonationService.class)))
                .addFilters((request, response, chain) -> {
                    var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new UsernamePasswordAuthenticationToken(admin.getEmail(), "unused"));
                    org.springframework.security.core.context.SecurityContextHolder.setContext(context);
                    try { chain.doFilter(request, response); }
                    finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
                }).build();
    }

    @Test void filtersUseAssignedHospitalAndCombineCriteria() throws Exception {
        var first = new BloodRequest();
        first.setBloodType(BloodType.O_POSITIVE);
        first.setUrgency(Urgency.HIGH);
        var other = new BloodRequest();
        other.setBloodType(BloodType.O_POSITIVE);
        other.setUrgency(Urgency.NORMAL);
        var wrongType = new BloodRequest();
        wrongType.setUrgency(Urgency.HIGH);
        when(requests.getRequestsForHospital(hospital,RequestStatus.PENDING))
                .thenReturn(java.util.List.of(first, other, wrongType));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/hospital/requests")
                .param("hospitalId","99").param("status","PENDING").param("type","O_POSITIVE").param("urgency","HIGH"))
                .andExpect(model().attribute("requests",java.util.List.of(first)));
        var visit = new BloodDonation();
        visit.setPreferredDate(java.time.LocalDate.of(2027,1,2));
        when(donations.findByHospitalAndStatusWithDetailsOrderByPreferredDateAsc(hospital,DonationStatus.APPROVED))
                .thenReturn(java.util.List.of(visit,new BloodDonation()));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/hospital/donations")
                .param("hospitalId","99").param("status","APPROVED").param("date","2027-01-02"))
                .andExpect(model().attribute("donations",java.util.List.of(visit)));
    }

    @Test void staleAndInvalidStockResponsesExplainHowToRetry() throws Exception {
        when(inventory.updateStock(eq(hospital), eq(BloodType.O_POSITIVE), anyInt(), anyInt(), anyLong(), anyString(), eq(admin)))
                .thenThrow(new IllegalArgumentException("Stock has changed. Reload the page and try again."));
        mvc.perform(post("/hospital/inventory/update").param("bloodType", "O_POSITIVE")
                .param("unitsAvailable", "3").param("lowStockThreshold", "5").param("version", "0").param("reason", "Synthetic count"))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Stock has changed. Reload the page and try again."));
    }

    @Test void concurrentDatabaseConflictReturnsSafeMessage() throws Exception {
        when(inventory.updateStock(eq(hospital), eq(BloodType.O_POSITIVE), anyInt(), anyInt(), anyLong(), anyString(), eq(admin)))
                .thenThrow(new OptimisticLockingFailureException("Internal persistence details"));
        mvc.perform(post("/hospital/inventory/update").param("bloodType", "O_POSITIVE")
                .param("unitsAvailable", "3").param("lowStockThreshold", "5").param("version", "0").param("reason", "Synthetic count"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Stock has changed. Reload the page and try again."));
    }

    @Test void thresholdResponseReturnsPersistedVersionAndStock() throws Exception {
        BloodInventory row = new BloodInventory(); row.setUnitsAvailable(7); row.setLowStockThreshold(2);
        row.setVersion(8L); row.setLastUpdated(LocalDateTime.of(2026, 12, 11, 10, 0));
        when(inventory.updateThreshold(hospital, BloodType.O_POSITIVE, 2, admin)).thenReturn(row);
        mvc.perform(post("/hospital/inventory/threshold").param("bloodType", "O_POSITIVE").param("lowStockThreshold", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(8))
                .andExpect(jsonPath("$.unitsAvailable").value(7)).andExpect(jsonPath("$.lowStockThreshold").value(2));
    }
}
