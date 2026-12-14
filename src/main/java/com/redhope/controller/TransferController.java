package com.redhope.controller;

import com.redhope.enums.BloodType;
import com.redhope.service.TransferService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;

@Controller
@RequestMapping("/hospital/transfers")
public class TransferController {
    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    @GetMapping
    public String index(Principal principal, Model model) {
        model.addAllAttributes(service.page(principal.getName()));
        return "hospital/transfers";
    }

    @PostMapping
    public String request(Principal principal, @RequestParam long sender, @RequestParam BloodType type,
                          @RequestParam int units) {
        service.request(principal.getName(), sender, type, units);
        return "redirect:/hospital/transfers";
    }

    @PostMapping("/{id}")
    public String act(Principal principal, @PathVariable long id, @RequestParam long revision,
                      @RequestParam TransferService.Action action, @RequestParam(required=false) Integer quantity,
                      @RequestParam(required=false) Long choice, @RequestParam(required=false) String note) {
        service.act(principal.getName(), id, revision, action, quantity, choice, note);
        return "redirect:/hospital/transfers";
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public String invalid(RedirectAttributes redirect) {
        redirect.addFlashAttribute("invalidTransfer", true);
        return "redirect:/hospital/transfers";
    }
}
