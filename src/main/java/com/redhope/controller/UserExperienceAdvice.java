package com.redhope.controller;

import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.repository.UserRepository;
import com.redhope.service.*;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

/** A scoped shell: shared hospital/admin templates retain their existing presentation. */
@ControllerAdvice(assignableTypes = {UserController.class, RequestWorkflowController.class,
        DonationWorkflowController.class, NotificationController.class, UrgentNeedController.class,
        UserExperienceController.class})
public class UserExperienceAdvice {
    private final UserRepository users;
    private final NotificationOutboxService notifications;
    private final UserOverviewService overview;
    private final LocationService locations;
    public UserExperienceAdvice(UserRepository users, NotificationOutboxService notifications, UserOverviewService overview, LocationService locations) {
        this.locations = locations;
        this.users = users; this.notifications = notifications; this.overview = overview;
    }
    @ModelAttribute
    public void shell(Principal principal, HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response, Model model) {
        if (principal == null || !request.getRequestURI().startsWith("/user/")) return;
        User actor = users.findByEmail(principal.getName()).orElse(null);
        if (actor == null || actor.getRole() != Role.ROLE_USER) return;
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("userExperience", true);
        model.addAttribute("uiUser", actor);
        // A form with validation errors renders at the POST route.
        String userPath = switch (request.getRequestURI()) {
            case "/user/requests" -> "/user/request-blood";
            case "/user/donations" -> "/user/donate-blood";
            default -> request.getRequestURI();
        };
        model.addAttribute("userPath", userPath);
        model.addAttribute("unreadCount", notifications.unreadCount(actor));
        if (request.getRequestURI().equals("/user/dashboard")) {
            model.addAttribute("overview", overview.overview(actor));
            model.addAttribute("savedHospitals", locations.saved(actor));
        }
    }
}
