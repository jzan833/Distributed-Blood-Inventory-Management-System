package com.redhope.controller;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.redhope.dto.EligibilityDTO;
import com.redhope.dto.UrgentNeedDTO;
import com.redhope.dto.request.BloodRequestDTO;
import com.redhope.dto.request.DonationDTO;
import com.redhope.entity.BloodRequest;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.repository.UserRepository;
import com.redhope.service.BloodRequestService;   
import com.redhope.service.DashboardService;
import com.redhope.service.DonationService;
import com.redhope.entity.BloodDonation;

@Controller
@RequestMapping("/user")
public class UserController {

    private final UserRepository userRepository;
    private final DashboardService dashboardService;
    private final BloodRequestService bloodRequestService;
    private final DonationService donationService;

    public UserController(UserRepository userRepository,
                          DashboardService dashboardService,
                          BloodRequestService bloodRequestService,
                          DonationService donationService) {
        this.userRepository = userRepository;
        this.dashboardService = dashboardService;
        this.bloodRequestService = bloodRequestService;
        this.donationService = donationService;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model) {
        User user = getCurrentUser();

        EligibilityDTO eligibility = dashboardService.getEligibility(user);
        List<UrgentNeedDTO> urgentNeeds = dashboardService.getUrgentNeeds(user);

        model.addAttribute("userName", user.getFullName());
        model.addAttribute("bloodType", user.getBloodType()==null?"Unspecified / မသိသေးပါ":user.getBloodType().getDisplayName());
        model.addAttribute("bloodTypeClass", getBloodTypeCssClass(user.getBloodType()));
        model.addAttribute("eligibility", eligibility);
        model.addAttribute("urgentNeeds", urgentNeeds);

        return "user/dashboard";
    }

    @GetMapping("/request-blood")
    public String requestBloodForm(Model model) {
        try {
            User user = getCurrentUser();
            var hospitals = bloodRequestService.applicationDestinations();
            BloodRequestDTO dto = new BloodRequestDTO();
            if (user.getBloodType()!=null) dto.setBloodType(user.getBloodType().name());
            dto.setContactPhone(user.getPhone());
            dto.setUrgency("NORMAL");

            model.addAttribute("syntheticEvidenceEnabled", bloodRequestService.isSyntheticEvidenceEnabled());
            model.addAttribute("bloodRequestDTO", dto);
            model.addAttribute("hospitals", hospitals);
            model.addAttribute("bloodTypes", BloodType.values());
            model.addAttribute("urgencies", com.redhope.enums.Urgency.values());
            model.addAttribute("userBloodType", user.getBloodType()==null?"Unspecified":user.getBloodType().getDisplayName());
            model.addAttribute("userName", user.getFullName());
            return "user/request-blood";
        } catch (Exception e) {
            System.err.println("ERROR in requestBloodForm: " + e.getMessage());
            e.printStackTrace();
            throw e;
        }
    }

    @PostMapping("/requests")
    public String submitBloodRequest(@Valid @ModelAttribute("bloodRequestDTO") BloodRequestDTO bloodRequestDTO,
                                     BindingResult bindingResult,
                                     Model model,
                                     RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            User user = getCurrentUser();
            model.addAttribute("syntheticEvidenceEnabled", bloodRequestService.isSyntheticEvidenceEnabled());
            model.addAttribute("hospitals", bloodRequestService.applicationDestinations());
            model.addAttribute("bloodTypes", BloodType.values());
            model.addAttribute("urgencies", com.redhope.enums.Urgency.values());
            model.addAttribute("userBloodType", user.getBloodType()==null?"Unspecified":user.getBloodType().getDisplayName());
            model.addAttribute("userName", user.getFullName());
            return "user/request-blood";
        }

        User user = getCurrentUser();

        try {
            BloodRequest savedRequest = bloodRequestService.submitDirectoryRequest(bloodRequestDTO, user);
            redirectAttributes.addFlashAttribute("successMessage",
                    "Your blood request is pending hospital confirmation.");

            return "redirect:/user/requests/" + savedRequest.getId();
        } catch (IllegalArgumentException e) {
            model.addAttribute("errorMessage", e.getMessage());
            model.addAttribute("syntheticEvidenceEnabled", bloodRequestService.isSyntheticEvidenceEnabled());
            model.addAttribute("hospitals", bloodRequestService.applicationDestinations());
            model.addAttribute("bloodTypes", BloodType.values());
            model.addAttribute("urgencies", com.redhope.enums.Urgency.values());
            model.addAttribute("userBloodType", user.getBloodType()==null?"Unspecified":user.getBloodType().getDisplayName());
            model.addAttribute("userName", user.getFullName());
            return "user/request-blood";
        }
    }

    @GetMapping("/donate-blood")
    public String donateBloodForm(Model model) {
        try {
            User user = getCurrentUser();
            EligibilityDTO eligibility = dashboardService.getEligibility(user);
            var hospitals = bloodRequestService.applicationDestinations();
            DonationDTO dto = new DonationDTO();

            model.addAttribute("userName", user.getFullName());
            model.addAttribute("eligibility", eligibility);
            model.addAttribute("hospitals", hospitals);
            model.addAttribute("donationDTO", dto);
            return "user/donate-blood";
        } catch (Exception e) {
            System.err.println("ERROR in donateBloodForm: " + e.getMessage());
            e.printStackTrace();
            throw e;
        }
    }

    @PostMapping("/donations")
    public String submitDonation(@Valid @ModelAttribute("donationDTO") DonationDTO donationDTO,
                                 BindingResult bindingResult,
                                 Model model,
                                 RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            User user = getCurrentUser();
            model.addAttribute("userName", user.getFullName());
            model.addAttribute("eligibility", dashboardService.getEligibility(user));
            model.addAttribute("syntheticEvidenceEnabled", bloodRequestService.isSyntheticEvidenceEnabled());
            model.addAttribute("hospitals", bloodRequestService.applicationDestinations());
            return "user/donate-blood";
        }

        User user = getCurrentUser();

        try {
            BloodDonation submitted = donationService.submitDirectoryDonation(donationDTO, user);
            redirectAttributes.addFlashAttribute("successMessage",
                    "Your donation application is pending hospital confirmation.");
            return "redirect:/user/donations/" + submitted.getId();
        } catch (IllegalArgumentException e) {
            model.addAttribute("errorMessage", e.getMessage());
            model.addAttribute("userName", user.getFullName());
            model.addAttribute("eligibility", dashboardService.getEligibility(user));
            model.addAttribute("syntheticEvidenceEnabled", bloodRequestService.isSyntheticEvidenceEnabled());
            model.addAttribute("hospitals", bloodRequestService.applicationDestinations());
            return "user/donate-blood";
        }
    }

    @GetMapping("/history")
    public String history(Model model) {
        User user = getCurrentUser();
        List<BloodRequest> requests = bloodRequestService.getUserRequests(user);
        List<BloodDonation> donations = donationService.getUserDonations(user);

        model.addAttribute("userName", user.getFullName());
        model.addAttribute("requests", requests);
        model.addAttribute("donations", donations);
        return "user/history";
    }

    private User getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authentication.getName();
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new IllegalStateException("User not found: " + email));
    }

    private String getBloodTypeCssClass(BloodType bloodType) {
        if (bloodType==null) return "bg-secondary";
        switch (bloodType) {
            case O_POSITIVE:
            case O_NEGATIVE:
                return "bg-success";
            case A_POSITIVE:
            case A_NEGATIVE:
            case B_POSITIVE:
            case B_NEGATIVE:
                return "bg-warning text-dark";
            case AB_POSITIVE:
            case AB_NEGATIVE:
                return "bg-danger";
            default:
                return "bg-secondary";
        }
    }
}
