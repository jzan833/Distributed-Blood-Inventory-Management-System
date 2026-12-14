package com.redhope.controller;

import com.redhope.repository.UserRepository;
import com.redhope.service.NotificationOutboxService;
import java.security.Principal;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class UserExperienceController {
    private final UserRepository users;
    private final NotificationOutboxService notifications;
    public UserExperienceController(UserRepository users, NotificationOutboxService notifications) {
        this.users = users; this.notifications = notifications;
    }
    @GetMapping("/user/notification-preview")
    public String preview(Principal principal, Model model, HttpServletResponse response) {
        if (principal == null) throw new AccessDeniedException("Sign in first.");
        var actor = users.findByEmail(principal.getName()).orElseThrow(() -> new AccessDeniedException("Account unavailable."));
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("previewItems", notifications.preview(actor));
        return "fragments/user :: notificationItems";
    }
}
