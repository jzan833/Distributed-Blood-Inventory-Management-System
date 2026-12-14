package com.redhope.controller;

import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.repository.UserRepository;
import com.redhope.service.SupportService;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Controller
public class SupportController {
    private final SupportService support;
    private final UserRepository users;

    public SupportController(SupportService support, UserRepository users) {
        this.support = support;
        this.users = users;
    }

    private User actor(Principal principal) {
        return users.findByEmail(principal.getName()).orElseThrow(() -> new AccessDeniedException("Sign in required."));
    }

    private String base(User actor) {
        return switch (actor.getRole()) {
            case ROLE_USER -> "/user/support";
            case ROLE_HOSPITAL_ADMIN -> "/hospital/support";
            case ROLE_SUPER_ADMIN -> "/admin/support";
        };
    }

    @GetMapping({"/user/support","/hospital/support","/admin/support",
            "/user/support/{id}","/hospital/support/{id}","/admin/support/{id}"})
    public String page(Principal principal, Model model, @PathVariable(required=false) Long id) {
        User actor = actor(principal);
        model.addAttribute("base",base(actor));
        model.addAttribute("staff",actor.getRole()==Role.ROLE_SUPER_ADMIN);
        model.addAttribute("topics",SupportService.Topic.values());
        model.addAttribute("actions",SupportService.FollowUp.values());
        if (id == null) model.addAttribute("tickets",support.tickets(actor));
        else model.addAllAttributes(support.conversation(actor,id));
        return "support";
    }

    @GetMapping({"/user/support/responses/{response}","/hospital/support/responses/{response}"})
    public String response(Principal principal, @PathVariable long response) {
        User actor = actor(principal);
        return "redirect:"+base(actor)+"/"+support.responseTicket(actor,response);
    }

    private <E extends Enum<E>> E choice(HttpServletRequest request, Class<E> type) {
        if (!Set.of("choice","_csrf").containsAll(request.getParameterMap().keySet())
                || request.getParameterValues("choice")==null || request.getParameterValues("choice").length!=1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        try {
            return Enum.valueOf(type, request.getParameter("choice"));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    @PostMapping(value={"/user/support","/hospital/support"}, consumes="application/x-www-form-urlencoded")
    public String open(Principal principal, HttpServletRequest request) {
        User actor = actor(principal);
        return "redirect:"+base(actor)+"/"+support.open(actor,choice(request,SupportService.Topic.class));
    }

    @PostMapping(value={"/user/support/{id}","/hospital/support/{id}"}, consumes="application/x-www-form-urlencoded")
    public String follow(Principal principal, @PathVariable long id, HttpServletRequest request) {
        User actor = actor(principal);
        support.followUp(actor,id,choice(request,SupportService.FollowUp.class));
        return "redirect:"+base(actor)+"/"+id;
    }

    @PostMapping(value="/admin/support/{id}", consumes="application/x-www-form-urlencoded")
    public String reply(Principal principal, @PathVariable long id, @RequestParam String response) {
        try {
            support.reply(actor(principal),id,response);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return "redirect:/admin/support/"+id;
    }
}
