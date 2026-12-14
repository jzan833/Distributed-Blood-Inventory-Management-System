package com.redhope.controller;

import com.redhope.service.OperatorAccountService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class AccountRecoveryController {
    private final OperatorAccountService recovery;
    public AccountRecoveryController(OperatorAccountService recovery) { this.recovery = recovery; }
    @GetMapping("/account/recovery")
    public String form(HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer"); response.setHeader("Cache-Control", "no-store");
        return "public/account-recovery";
    }
    @PostMapping("/account/recovery")
    public String confirm(@RequestParam long id, @RequestParam String token, Model model, HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "no-referrer"); response.setHeader("Cache-Control", "no-store");
        model.addAttribute("success", recovery.completeRecovery(id, token));
        return "public/account-recovery-result";
    }
}
