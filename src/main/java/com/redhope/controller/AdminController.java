package com.redhope.controller;

import java.util.*;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.enums.HospitalStatus;
import com.redhope.enums.Role;
import com.redhope.enums.UserStatus;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import com.redhope.repository.InventoryAdjustmentRepository;
import com.redhope.service.OperationsService;
import com.redhope.service.HospitalService;
import com.redhope.service.UserService;




@Controller
@RequestMapping("/admin")
public class AdminController {

    private final UserRepository userRepository;
    private final HospitalRepository hospitalRepository;
    private final OperationsService operations;
    private final HospitalService hospitalService;
    private final UserService userService;
    private final InventoryAdjustmentRepository inventoryAdjustments;

    public AdminController(UserRepository userRepository,
                           HospitalRepository hospitalRepository,
                           OperationsService operations,
                           HospitalService hospitalService,
                           UserService userService, InventoryAdjustmentRepository inventoryAdjustments) {
        this.userRepository = userRepository;
        this.hospitalRepository = hospitalRepository;
        this.operations = operations;
        this.hospitalService = hospitalService;
        this.userService = userService;
        this.inventoryAdjustments = inventoryAdjustments;
    }

    @GetMapping("/reports")
    public String reports(Model model,
            @RequestParam(defaultValue="REQUESTS") com.redhope.service.OperationsService.ReportKind kind,
            @RequestParam(required=false) Long siteId, @RequestParam(required=false) String region,
            @RequestParam(required=false) java.time.LocalDate from,
            @RequestParam(required=false) java.time.LocalDate to, @RequestParam(defaultValue="0") int page) {
        model.addAllAttributes(operations.reports(getCurrentUser(), kind, siteId, region, from, to, page));
        return "admin/reports";
    }

    @GetMapping("/activity")
    public String activity(Model model, @RequestParam(required = false) Long before) {
        var rows = operations.history(getCurrentUser(), before);
        model.addAttribute("adminActivity", rows.stream().limit(50).toList());
        if (rows.size() > 50) model.addAttribute("older", rows.get(49).get("id"));
        return "admin/activity";
    }

    @GetMapping("/inventory-adjustments")
    public String inventoryAdjustments(Model model, @RequestParam(defaultValue = "0") int page) {
        getCurrentUser();
        model.addAttribute("adjustments", inventoryAdjustments.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(Math.max(0, page), 100)));
        return "admin/inventory-adjustments";
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model,
            @RequestParam(required=false) java.time.LocalDate from,
            @RequestParam(required=false) java.time.LocalDate to, @RequestParam(defaultValue = "7") int range,
            @RequestParam(required = false) Long siteId, @RequestParam(required = false) String region) {
        User admin = getCurrentUser();
        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("range", range == 30 || range == 1 ? range : 7);
        try {
            model.addAllAttributes(operations.network(admin, range, siteId, region,from,to));
        } catch (org.springframework.dao.DataAccessException unavailable) {
            model.addAttribute("unavailable", true);
        }
        return "admin/dashboard";
    }

    @GetMapping("/hospitals")
    public String hospitals(Model model,
                            @RequestParam(required = false) String city,
                            @RequestParam(required = false) Long siteId,
                            @RequestParam(required = false) String region,
                            @RequestParam(required = false) String status) {
        User admin = getCurrentUser();

        List<Hospital> hospitals = hospitalService.getAllHospitals().stream()
                .filter(h -> siteId == null || siteId.equals(h.getId()))
                .filter(h -> region == null || region.isBlank() || region.equals(h.getRegion())).toList();

        if (city != null && !city.trim().isEmpty()) {
            String cityFilter = city.trim().toLowerCase();
            hospitals = hospitals.stream()
                    .filter(h -> h.getCity() != null && h.getCity().toLowerCase().contains(cityFilter))
                    .collect(Collectors.toList());
        }

        if (status != null && !status.trim().isEmpty()) {
            try {
                HospitalStatus hospitalStatus = HospitalStatus.valueOf(status.trim().toUpperCase());
                hospitals = hospitals.stream()
                        .filter(h -> h.getStatus() == hospitalStatus)
                        .collect(Collectors.toList());
            } catch (IllegalArgumentException e) {
                // ignore invalid status filter
            }
        }

        Map<Long, String> adminNames = hospitalService.getHospitalAdminNames(hospitals);
        Map<Long, String> adminEmails = hospitalService.getHospitalAdminEmails(hospitals);

        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("hospitals", hospitals);
        model.addAttribute("adminNames", adminNames);
        model.addAttribute("adminEmails", adminEmails);
        model.addAttribute("hospitalStatuses", HospitalStatus.values());
        model.addAttribute("currentCityFilter", city != null ? city : "");
        model.addAttribute("currentStatusFilter", status != null ? status.toUpperCase() : "");

        return "admin/hospitals";
    }

    @PostMapping("/hospitals")
    public String createHospital(@org.springframework.web.bind.annotation.ModelAttribute HospitalService.Listing listing, @RequestParam String name,
                                 @RequestParam String city,
                                 @RequestParam String address,
                                 @RequestParam String contactEmail,
                                 @RequestParam String contactPhone,
                                 @RequestParam(required = false) String adminUsername,
                                 @RequestParam(required = false) String adminEmail,
                                 @RequestParam(required = false) String tempPassword,
                                 RedirectAttributes redirectAttributes) {
        try {
            User admin = getCurrentUser();
            hospitalService.registerHospital(name, city, address, contactEmail, contactPhone,
                    adminUsername, adminEmail, tempPassword, admin, listing);
            redirectAttributes.addFlashAttribute("successMessage", "Hospital registered. The admin can request a new setup link through password reset if the email does not arrive.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/admin/hospitals";
    }

    @PostMapping("/hospitals/{id}/connect")
    public String connect(@PathVariable long id, @RequestParam String email,
                          @RequestParam String reference, RedirectAttributes flash) {
        try {
            hospitalService.connectPending(id,email,reference,getCurrentUser());
            flash.addFlashAttribute("successMessage","Hospital connected. Setup email queued.");
        } catch (IllegalArgumentException ex) {
            flash.addFlashAttribute("errorMessage",ex.getMessage());
        }
        return "redirect:/admin/hospitals";
    }

    @PostMapping("/hospitals/{id}/edit")
    public String updateHospital(@PathVariable Long id, @RequestParam String reason,
                                 @RequestParam String name,
                                 @RequestParam String city,
                                 @RequestParam String address,
                                 @RequestParam String contactEmail,
                                 @RequestParam String contactPhone,
                                 @RequestParam(required = false) String photoData,
                                 RedirectAttributes redirectAttributes) {
        try {
            User admin = getCurrentUser();
            hospitalService.updateProfile(id, name, city, address, contactEmail, contactPhone, admin, photoData, reason);
            redirectAttributes.addFlashAttribute("successMessage", "Hospital updated successfully.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/admin/hospitals";
    }

    @PostMapping("/hospitals/{id}/suspend")
    public String suspendHospital(@PathVariable Long id, @RequestParam String reason,
                                  RedirectAttributes redirectAttributes) {
        try {
            User admin = getCurrentUser();
            Hospital hospital = hospitalService.toggleHospitalStatus(id, admin, reason);
            String message = hospital.getStatus() == HospitalStatus.SUSPENDED
                    ? "Hospital suspended successfully."
                    : "Hospital activated successfully.";
            redirectAttributes.addFlashAttribute("successMessage", message);
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/admin/hospitals";
    }

    @GetMapping("/users")
    public String users(Model model,
                        @RequestParam(required = false) String name,
                        @RequestParam(required = false) String email,
                        @RequestParam(required = false) BloodType bloodType,
                        @RequestParam(required = false) UserStatus status) {
        User admin = getCurrentUser();

        List<User> users = userService.searchUsers(name, email, bloodType, status);

        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("users", users);
        model.addAttribute("bloodTypes", BloodType.values());
        model.addAttribute("userStatuses", UserStatus.values());
        model.addAttribute("currentNameFilter", name != null ? name : "");
        model.addAttribute("currentEmailFilter", email != null ? email : "");
        model.addAttribute("currentBloodTypeFilter", bloodType != null ? bloodType.name() : "");
        model.addAttribute("currentStatusFilter", status != null ? status.name() : "");

        return "admin/users";
    }

    @PostMapping("/users/{id}/ban")
    public String banUser(@PathVariable Long id,
                          RedirectAttributes redirectAttributes,
                          @RequestParam String reason) {
        try {
            User admin = getCurrentUser();
            UserStatus status = operations.changeAccount(admin, id, reason);
            redirectAttributes.addFlashAttribute("successMessage", "Account status: " + status);
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/admin/users";
    }

    private User getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authentication.getName();
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new IllegalStateException("User not found: " + email));
    }
}
