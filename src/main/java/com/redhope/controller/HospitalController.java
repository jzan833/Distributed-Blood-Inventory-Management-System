package com.redhope.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.security.core.Authentication;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.redhope.entity.BloodDonation;
import com.redhope.entity.BloodInventory;
import com.redhope.entity.BloodRequest;
import com.redhope.entity.Hospital;
import com.redhope.entity.User;
import com.redhope.enums.BloodType;
import com.redhope.enums.DonationStatus;
import com.redhope.enums.RequestStatus;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import com.redhope.repository.BloodDonationRepository;
import com.redhope.service.OperationsService;
import com.redhope.service.DonationService;
import com.redhope.service.InventoryService;
import com.redhope.service.BloodRequestService;

import jakarta.servlet.http.HttpServletRequest;

@Controller
@RequestMapping("/hospital")
public class HospitalController {

    private final UserRepository userRepository;
    private final HospitalRepository hospitalRepository;
    private final OperationsService operations;
    private final InventoryService inventoryService;
    private final BloodRequestService bloodRequestService;
    private final BloodDonationRepository bloodDonationRepository;
    private final DonationService donationService;

    public HospitalController(UserRepository userRepository,
                            HospitalRepository hospitalRepository,
                            OperationsService operations,
                            InventoryService inventoryService,
                            BloodRequestService bloodRequestService,
                            BloodDonationRepository bloodDonationRepository,
                            DonationService donationService) {
        this.userRepository = userRepository;
        this.hospitalRepository = hospitalRepository;
        this.operations = operations;
        this.inventoryService = inventoryService;
        this.bloodRequestService = bloodRequestService;
        this.bloodDonationRepository = bloodDonationRepository;
        this.donationService = donationService;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model,
            @RequestParam(required=false) java.time.LocalDate from,
            @RequestParam(required=false) java.time.LocalDate to, @RequestParam(defaultValue = "7") int range) {
        User admin = getCurrentUser();
        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("range", range == 30 || range == 1 ? range : 7);
        try {
            Hospital hospital = hospitalRepository.findById(java.util.Objects.requireNonNullElse(admin.getHospitalId(), -1L)).orElse(null);
            if (hospital == null || admin.getHospitalId() == null) {
                model.addAttribute("unassigned", true);
                return "hospital/dashboard";
            }
            model.addAttribute("hospitalName", hospital.getName());
            model.addAttribute("hospitalSuspended", hospital.getStatus() != com.redhope.enums.HospitalStatus.ACTIVE);
            model.addAllAttributes(operations.hospital(admin, range,from,to));
        } catch (org.springframework.dao.DataAccessException unavailable) {
            model.addAttribute("unavailable", true);
        }
        return "hospital/dashboard";
    }

    @GetMapping("/inventory")
    public String inventory(Model model) {
        User admin = getCurrentUser();
        Hospital hospital = getHospital(admin);

        List<BloodInventory> inventory = inventoryService.getInventoryForHospital(hospital);

        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("hospitalName", hospital.getName());
        model.addAttribute("inventory", inventory);
        model.addAttribute("bloodTypes", BloodType.values());

        return "hospital/inventory";
    }

    @PostMapping("/inventory/update")
    @ResponseBody
    public Map<String, Object> updateStock(@RequestParam("bloodType") String bloodType,
                                           @RequestParam("unitsAvailable") int unitsAvailable,
                                           @RequestParam("lowStockThreshold") int lowStockThreshold,
                                           @RequestParam("version") long version,
                                           @RequestParam("reason") String reason) {
        User admin = getCurrentUser();
        Hospital hospital = getHospital(admin);
        BloodType type = BloodType.valueOf(bloodType);

        BloodInventory updated = inventoryService.updateStock(hospital, type, unitsAvailable, lowStockThreshold, version, reason, admin);

        return Map.of(
                "success", true,
                "bloodType", type.name(),
                "unitsAvailable", updated.getUnitsAvailable(),
                "lowStockThreshold", updated.getLowStockThreshold(),
                "version", updated.getVersion(),
                "confirmedAt", updated.getConfirmedAt().toString(),
                "lastUpdated", updated.getLastUpdated().toString()
        );
    }

    @PostMapping("/inventory/threshold")
    @ResponseBody
    public Map<String, Object> updateThreshold(@RequestParam("bloodType") String bloodType,
                                               @RequestParam("lowStockThreshold") int lowStockThreshold) {
        User admin = getCurrentUser();
        Hospital hospital = getHospital(admin);
        BloodType type = BloodType.valueOf(bloodType);

        BloodInventory updated = inventoryService.updateThreshold(hospital, type, lowStockThreshold, admin);

        return Map.of(
                "success", true,
                "bloodType", type.name(),
                "lowStockThreshold", updated.getLowStockThreshold(),
                "unitsAvailable", updated.getUnitsAvailable(),
                "version", updated.getVersion(),
                "lastUpdated", updated.getLastUpdated().toString()
        );
    }

    @ExceptionHandler({IllegalArgumentException.class, OptimisticLockingFailureException.class})
    @ResponseBody
    public ResponseEntity<Map<String, Object>> inventoryError(RuntimeException exception) {
        boolean conflict = exception instanceof OptimisticLockingFailureException;
        String message = conflict ? "Stock has changed. Reload the page and try again." : exception.getMessage();
        return ResponseEntity.status(conflict ? 409 : 400)
                .body(Map.of("success", false, "message", message));
    }

    @GetMapping("/requests")
    public String requests(Model model, @RequestParam(required = false) String status,
            @RequestParam(required = false) BloodType type,
            @RequestParam(required = false) com.redhope.enums.Urgency urgency,
            @RequestParam(defaultValue = "false") boolean cancellation) {
        User admin = getCurrentUser();
        Hospital hospital = getHospital(admin);
        model.addAttribute("hospitalSuspended", hospital.getStatus() != com.redhope.enums.HospitalStatus.ACTIVE);

        List<BloodRequest> requests;
        if (status != null && !status.isEmpty()) {
            try {
                RequestStatus requestStatus = RequestStatus.valueOf(status.toUpperCase());
                requests = bloodRequestService.getRequestsForHospital(hospital, requestStatus);
            } catch (IllegalArgumentException e) {
                requests = bloodRequestService.getRequestsForHospital(hospital);
            }
        } else {
            requests = bloodRequestService.getRequestsForHospital(hospital);
        }

        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("hospitalName", hospital.getName());
        model.addAttribute("types", BloodType.values());
        model.addAttribute("urgencies", com.redhope.enums.Urgency.values());
        model.addAttribute("requests", requests.stream()
                .filter(row -> type == null || row.getBloodType() == type)
                .filter(row -> urgency == null || row.getUrgency() == urgency)
                .filter(row -> !cancellation || row.isCancellationRequested() &&
                        List.of(RequestStatus.PENDING, RequestStatus.INFORMATION_REQUESTED, RequestStatus.APPROVED).contains(row.getStatus()))
                .toList());
        model.addAttribute("currentFilter", status != null ? status.toUpperCase() : "ALL");
        model.addAttribute("requestStatuses", RequestStatus.values());

        long pendingCount = bloodRequestService.getRequestsForHospital(hospital, RequestStatus.PENDING).size();
        long approvedCount = bloodRequestService.getRequestsForHospital(hospital, RequestStatus.APPROVED).size();
        long rejectedCount = bloodRequestService.getRequestsForHospital(hospital, RequestStatus.REJECTED).size();
        long completedCount = bloodRequestService.getRequestsForHospital(hospital, RequestStatus.COMPLETED).size();

        model.addAttribute("pendingCount", pendingCount);
        model.addAttribute("approvedCount", approvedCount);
        model.addAttribute("rejectedCount", rejectedCount);
        model.addAttribute("completedCount", completedCount);

        return "hospital/requests";
    }

    @GetMapping("/donations")
    public String donations(Model model, @RequestParam(required = false) String status,
            @RequestParam(required = false) LocalDate date,
            @RequestParam(defaultValue = "false") boolean awaiting) {
        User admin = getCurrentUser();
        Hospital hospital = getHospital(admin);
        model.addAttribute("hospitalSuspended", hospital.getStatus() != com.redhope.enums.HospitalStatus.ACTIVE);

        List<BloodDonation> donations;
        if (status != null && !status.isEmpty()) {
            try {
                DonationStatus donationStatus = DonationStatus.valueOf(status.toUpperCase());
                donations = bloodDonationRepository.findByHospitalAndStatusWithDetailsOrderByPreferredDateAsc(hospital, donationStatus);
            } catch (IllegalArgumentException e) {
                donations = bloodDonationRepository.findByHospitalWithDetailsListOrderByPreferredDateAsc(hospital);
            }
        } else {
            donations = bloodDonationRepository.findByHospitalWithDetailsListOrderByPreferredDateAsc(hospital);
        }

        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("hospitalName", hospital.getName());
        model.addAttribute("donations", donations.stream()
                .filter(row -> date == null || date.equals(row.getPreferredDate()))
                .filter(row -> !awaiting || row.getStatus() == DonationStatus.COMPLETED
                        && row.getCheckResult() == com.redhope.enums.DonationCheckResult.AWAITING)
                .toList());
        model.addAttribute("currentFilter", status != null ? status.toUpperCase() : "ALL");
        model.addAttribute("donationStatuses", DonationStatus.values());

        long pendingCount = bloodDonationRepository.countByHospitalAndStatus(hospital, DonationStatus.PENDING);
        long approvedCount = bloodDonationRepository.countByHospitalAndStatus(hospital, DonationStatus.APPROVED);
        long completedCount = bloodDonationRepository.countByHospitalAndStatus(hospital, DonationStatus.COMPLETED);
        long cancelledCount = bloodDonationRepository.countByHospitalAndStatus(hospital, DonationStatus.CANCELLED);

        model.addAttribute("pendingCount", pendingCount);
        model.addAttribute("approvedCount", approvedCount);
        model.addAttribute("completedCount", completedCount);
        model.addAttribute("cancelledCount", cancelledCount);

        return "hospital/donations";
    }

    private void addCommonAttributes(Model model) {
        User admin = getCurrentUser();
        Hospital hospital = getHospital(admin);
        model.addAttribute("adminName", admin.getFullName());
        model.addAttribute("hospitalName", hospital.getName());
    }

    private User getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authentication.getName();
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new IllegalStateException("User not found: " + email));
    }

    private Hospital getHospital(User admin) {
        if (admin.getHospitalId() == null) {
            throw new IllegalStateException("Hospital admin is not assigned to a hospital: " + admin.getEmail());
        }
        return hospitalRepository.findById(admin.getHospitalId())
                .orElseThrow(() -> new IllegalStateException("Hospital not found for admin: " + admin.getEmail()));
    }
}
