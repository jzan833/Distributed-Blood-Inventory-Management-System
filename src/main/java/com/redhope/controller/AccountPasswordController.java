package com.redhope.controller;

import com.redhope.enums.UserStatus;
import com.redhope.repository.UserRepository;
import com.redhope.service.AccountActionTokenService.Purpose;
import com.redhope.service.AccountMailService;
import com.redhope.service.PasswordResetService;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
public class AccountPasswordController {
    private final UserRepository users;
    private final AccountMailService mail;
    private final PasswordResetService passwords;
    public AccountPasswordController(UserRepository users, AccountMailService mail, PasswordResetService passwords) {
        this.users = users; this.mail = mail; this.passwords = passwords;
    }
    @GetMapping("/forgot-password") public String forgot() { return "public/forgot-password"; }
    @PostMapping("/forgot-password") @Transactional
    public String request(@RequestParam String email, Model model) {
        mail.validateBaseUrl();
        users.findByEmail(email.trim()).filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .ifPresent(u -> users.findLockedById(u.getId()).filter(locked -> locked.getStatus() == UserStatus.ACTIVE)
                        .filter(locked -> locked.getEmail().equalsIgnoreCase(email.trim()))
                        .ifPresent(locked -> mail.sendPasswordLink(locked.getId(), locked.getEmail(), Purpose.PASSWORD_RESET)));
        model.addAttribute("sent", true); return "public/forgot-password";
    }
    @GetMapping("/account/password")
    public String form(@RequestParam(required = false) Long id, @RequestParam(required = false) String token, @RequestParam(required = false) String purpose, Model model,
                       jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer"); response.setHeader("Cache-Control", "no-store");
        model.addAttribute("id", id); model.addAttribute("token", token); model.addAttribute("purpose", purpose);
        return "public/account-password";
    }
    @PostMapping("/account/password")
    public String submit(@RequestParam long id, @RequestParam String token, @RequestParam String purpose,
                         @RequestParam String password, Model model, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer"); response.setHeader("Cache-Control", "no-store");
        Purpose action = "setup".equals(purpose) ? Purpose.PASSWORD_SETUP : "reset".equals(purpose) ? Purpose.PASSWORD_RESET : null;
        if (action != null && passwords.change(id, token, password, action)) return "redirect:/login?passwordChanged";
        model.addAttribute("id", id); model.addAttribute("token", token); model.addAttribute("purpose", purpose);
        model.addAttribute("error", true); return "public/account-password";
    }
}
