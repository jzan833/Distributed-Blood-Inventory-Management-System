package com.redhope.controller;

import com.redhope.entity.User;
import com.redhope.repository.UserRepository;
import com.redhope.service.NotificationOutboxService;
import com.redhope.service.AccountMailQueue;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class NotificationController {
    private final NotificationOutboxService notifications;
    private final UserRepository users;
    private final AccountMailQueue accountMail;
    public NotificationController(NotificationOutboxService notifications, UserRepository users,AccountMailQueue accountMail) { this.notifications=notifications;this.users=users;this.accountMail=accountMail; }
    private User actor(Principal principal) {
        if (principal==null) throw new AccessDeniedException("Sign in first.");
        return users.findByEmail(principal.getName()).orElseThrow(() -> new AccessDeniedException("Account unavailable."));
    }
    @GetMapping({"/user/notifications","/hospital/notifications"})
    public String inbox(Principal principal, Model model) {
        User actor=actor(principal); model.addAttribute("items",notifications.inbox(actor));
        model.addAttribute("hospital",actor.getRole()==com.redhope.enums.Role.ROLE_HOSPITAL_ADMIN);
        return "notification/inbox";
    }
    @PostMapping({"/user/notifications/{id}/read","/hospital/notifications/{id}/read"})
    public String read(@PathVariable long id,Principal principal) {
        User actor=actor(principal); notifications.markRead(id,actor);
        return "redirect:"+(actor.getRole()==com.redhope.enums.Role.ROLE_HOSPITAL_ADMIN?"/hospital/notifications":"/user/notifications");
    }
    @GetMapping({"/user/notification-settings","/hospital/notification-settings","/admin/notification-settings"})
    public String settings(Principal principal,Model model) {
        User actor=actor(principal);model.addAttribute("preferences",notifications.preferences(actor));
        model.addAttribute("userAccount",actor.getRole()==com.redhope.enums.Role.ROLE_USER);
        model.addAttribute("settingsPath",settingsPath(actor));return "notification/settings";
    }
    private String settingsPath(User actor) {
        return (actor.getRole()==com.redhope.enums.Role.ROLE_USER?"/user":actor.getRole()==com.redhope.enums.Role.ROLE_HOSPITAL_ADMIN?"/hospital":"/admin")+"/notification-settings";
    }
    @PostMapping({"/user/notification-settings","/hospital/notification-settings","/admin/notification-settings"})
    public String settings(Principal principal,@RequestParam(defaultValue="false") boolean urgent,
            @RequestParam(defaultValue="false") boolean reminder,@RequestParam String language,RedirectAttributes flash) {
        User actor=actor(principal);notifications.updatePreferences(actor,urgent,reminder,language);
        flash.addFlashAttribute("successMessage","Notification settings saved / အသိပေးချက် ဆက်တင်များ သိမ်းပြီး");
        return "redirect:"+settingsPath(actor);
    }
    @GetMapping("/admin/notification-deliveries")
    public String problems(Principal principal,Model model) {
        User actor=actor(principal);model.addAttribute("deliveries",notifications.problems(actor));
        model.addAttribute("accountDeliveries",accountMail.problems(actor));return "notification/deliveries";
    }
    @PostMapping("/admin/account-mail/{id}/retry")
    public String retryAccount(@PathVariable long id,Principal principal,@RequestParam String reason,RedirectAttributes flash) {
        try { accountMail.retry(id,actor(principal),reason);flash.addFlashAttribute("successMessage","Account delivery queued; existing expiry is unchanged."); }
        catch(IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage",ex.getMessage()); }
        return "redirect:/admin/notification-deliveries";
    }
    @PostMapping("/admin/notification-deliveries/{id}/retry")
    public String retry(@PathVariable long id,Principal principal,@RequestParam String reason,RedirectAttributes flash) {
        try { notifications.retry(id,actor(principal),reason); flash.addFlashAttribute("successMessage","Delivery queued for retry."); }
        catch(IllegalArgumentException ex) { flash.addFlashAttribute("errorMessage",ex.getMessage()); }
        return "redirect:/admin/notification-deliveries";
    }
    @ExceptionHandler(AccessDeniedException.class) @ResponseStatus(HttpStatus.FORBIDDEN)
    public String denied() { return "error/403"; }
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ResponseBody
    public String invalid() { return "Invalid notification input."; }
}
