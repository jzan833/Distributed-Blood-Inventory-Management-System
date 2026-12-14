package com.redhope.controller;

import com.redhope.entity.User;
import com.redhope.enums.*;
import com.redhope.repository.UserRepository;
import com.redhope.service.DonationService;
import java.security.Principal;
import java.time.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class DonationWorkflowController {
    private final DonationService donations;
    private final UserRepository users;
    public DonationWorkflowController(DonationService donations, UserRepository users) { this.donations = donations; this.users = users; }
    private User actor(Principal principal) {
        if (principal == null) throw new AccessDeniedException("Sign in first.");
        return users.findByEmail(principal.getName()).orElseThrow(() -> new AccessDeniedException("Account unavailable."));
    }
    @GetMapping({"/user/donations/{id}", "/hospital/donations/{id}"})
    public String detail(@PathVariable Long id, Principal principal, Model model) {
        User actor = actor(principal);
        model.addAttribute("donation", donations.getVisibleDonation(id, actor));
        model.addAttribute("timeline", donations.getTimeline(id, actor));
        model.addAttribute("hospitalAdmin", actor.getRole() == Role.ROLE_HOSPITAL_ADMIN);
        model.addAttribute("bloodTypes", BloodType.values()); return "donation/detail";
    }
    @PostMapping("/hospital/donations/{id}/{action:approve|reject|information|alternative|complete|check|cancel}")
    public String hospitalAction(@PathVariable Long id, @PathVariable String action, Principal principal,
            @RequestParam String reason, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime time,
            @RequestParam(required = false) BloodType bloodType, @RequestParam(required = false) Boolean usable, RedirectAttributes flash) {
        User actor = actor(principal);
        if (actor.getRole() != Role.ROLE_HOSPITAL_ADMIN) throw new AccessDeniedException("Hospital admin required.");
        // Hospital identity comes from the private appointment, never a client-supplied hospital ID.
        var hospital = donations.getVisibleDonation(id, actor).getHospital();
        try {
            switch (action) {
                case "approve" -> donations.approveDonation(id, hospital, actor, reason);
                case "reject" -> donations.rejectDonation(id, hospital, actor, reason);
                case "information" -> donations.requestInformation(id, hospital, actor, reason);
                case "alternative" -> donations.proposeAlternative(id, hospital, actor, date, time, reason);
                case "complete" -> donations.completeDonation(id, hospital, actor, bloodType, reason);
                case "check" -> {
                    if (usable == null) throw new IllegalArgumentException("Choose passed or failed check.");
                    donations.checkDonation(id, hospital, actor, usable, reason);
                }
                case "cancel" -> donations.cancelDonation(id, hospital, actor, reason);
                default -> throw new IllegalArgumentException("Unknown action.");
            }
            flash.addFlashAttribute("successMessage", "Appointment updated. See its private timeline.");
        } catch (IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage", ex.getMessage()); }
        return "redirect:/hospital/donations/" + id;
    }
    @PostMapping("/user/donations/{id}/{action:respond|reschedule|accept|decline|cancel}")
    public String userAction(@PathVariable Long id, @PathVariable String action, Principal principal,
            @RequestParam String reason, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime time, RedirectAttributes flash) {
        User actor = actor(principal);
        try {
            switch (action) {
                case "respond" -> donations.respond(id, actor, reason);
                case "reschedule" -> donations.reschedule(id, actor, date, time, reason);
                case "accept" -> donations.acceptAlternative(id, actor, reason);
                case "decline" -> donations.declineAlternative(id, actor, reason);
                case "cancel" -> donations.cancelByDonor(id, actor, reason);
                default -> throw new IllegalArgumentException("Unknown action.");
            }
            flash.addFlashAttribute("successMessage", "Appointment updated. Changed dates require confirmation.");
        } catch (IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage", ex.getMessage()); }
        return "redirect:/user/donations/" + id;
    }
    @ExceptionHandler(AccessDeniedException.class) @ResponseStatus(HttpStatus.FORBIDDEN)
    public String denied() { return "error/403"; }
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.NOT_FOUND)
    public String missing() { return "error/404"; }
}
